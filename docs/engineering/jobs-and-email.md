# Background jobs and email

Status: implemented and tested in Task 3 (DEC-016). Spec: `.kiro/specs/email-and-jobs/`. This is the operating guide for feature authors and for whoever runs the system. Nothing here sends real email: the production provider, sender domain and DNS records are deferred (DEC-016, DEC-017).

## What exists

| Part | Package | Purpose |
|---|---|---|
| Job queue | `app.buildloft.jobs` | A PostgreSQL table, claimed with `FOR UPDATE SKIP LOCKED`, run by a bounded in-process worker |
| Email layer | `app.buildloft.email` | `EmailService.enqueue(...)` records a message and a send job in the caller's transaction. A job handler sends it later |
| Local mail | `docker-compose.yml` (profile `mail`) and Spring profile `mailpit` | Mailpit catches mail on loopback and delivers nothing |

There is no HTTP endpoint for either (SEC-EMAIL-007, `NoQueueEndpointTest`). Queue state is visible only through the health indicator (up or down, no details) and in-process metrics. Metrics are not exposed over HTTP yet: only `/actuator/health` is exposed. Exposing them is a decision for the deployment task.

## Delivery guarantees (FR-JOB-014, FR-EMAIL-005)

**Processing is at least once.** A job can run more than once, so every handler must be idempotent.

For email there is one narrow duplicate window. The handler calls the provider, then records SENT. If the process dies after the provider accepted the message and before SENT is written, the lease expires and the retry sends the message again. The window is a few milliseconds around one call. It cannot be closed without provider-side idempotency, which plain SMTP does not offer.

Consequences for feature authors:

- A verification or reset email must be safe to receive twice. In Task 4, the newest link must replace older ones, and using either link must give the same result.
- Do not put anything in an email whose second delivery is harmful (for example a one-time code that is consumed on first use and cannot be re-issued).
- `SendEmailHandlerTest.documentedDuplicateAFailureAfterTheProviderAcceptedTheMessageSendsItAgainOnRetry` pins this behavior so it cannot change by accident.

What is guaranteed: a message is never sent when the caller's transaction rolled back, a repeated request with the same idempotency key creates one message, and a message that already finished is skipped when its job runs again.

## How to send an email (for feature code)

```java
@Transactional
public void signUp(...) {
    // ... your own change ...
    EnqueueResult result = emailService.enqueue(new EmailRequest(
            "verify:" + userId + ":" + tokenId,   // idempotency key: no email address in it
            MessageType.VERIFICATION,
            "template.id", recipientAddress, Map.of("name", displayName),
            requesterKey));                        // optional: hashed IP or account id
}
```

Rules:

1. Call it inside a transaction. Outside one it throws (`MANDATORY`). The email then exists only if your change commits.
2. The idempotency key must identify the request, not the person. A key containing `@` is refused, because keys are kept for 14 days after the address is removed.
3. The call never contacts a provider and returns in milliseconds. It never throws for throttling.
4. **Account enumeration.** Sign-up, resend and recovery must answer identically and take similar time whether the address exists, was throttled or was suppressed. `EnqueueResult` tells you what happened for your own logs and metrics. Do not show it to the caller. Task 4 must test this at the HTTP level.
5. Add a template by registering an `EmailTemplate` bean. Every value placed in HTML is escaped (`HtmlEscaper`). Build links only through `EmailLinks`.

## Message lifecycle

`PENDING` becomes `SENT`, `FAILED` (permanent rejection or retries exhausted), `BLOCKED` (recipient not on the allow-list outside production) or `SUPPRESSED` (no provider, or a notification while the flag is off). `THROTTLED` rows are written at enqueue and never get a job.

The recipient address and the template parameters exist in the database only while a message is `PENDING`. Every path that finishes a message clears both in the same statement, and the constraint `email_terminal_scrubbed` makes the database refuse a finished row that still holds either (`EmailRetentionTest`). A message stuck in `PENDING` for 14 days is failed and scrubbed by maintenance before deletion.

The send job's payload holds only the message id. A finished job's payload is cleared.

## Safety controls

| Control | Behavior | Where |
|---|---|---|
| Default provider | `none`: sends nothing | `EmailProperties` |
| Allow-list | Outside production, only `*.test`, `example.com`, `example.org`, `example.net`, `localhost` receive anything. Others are `BLOCKED` | `RecipientPolicy` |
| Production guard | Startup fails with every problem listed if production uses the `log` or `recording` provider, a hash secret under 32 bytes, SMTP without STARTTLS, a loopback, private or Mailpit SMTP host, or a non-https or private base URL | `EmailProductionGuard`, checked by `EmailStartupGuardTest` against the real configuration |
| Throttle | Per message type: 5 per address per hour, plus per requester and global caps. Only accepted messages count, so a flood cannot extend a victim's lock-out. A per-address advisory lock keeps the limit exact under concurrency | `EmailService` |
| Circuit breaker | 5 consecutive temporary failures pause sending for 5 minutes. Jobs are deferred without using attempts. One probe resumes it | `CircuitBreaker` |
| No leaks | Logs carry the message id and outcome only. Provider error text is sanitized (addresses, URLs and long tokens replaced, 500 characters). Hashes use HMAC-SHA256 with a secret kept outside the database and are cleared after 24 hours | `ErrorSanitizer`, `EmailHasher`, `EmailLogLeakTest` |

The throttle numbers are starting values. The per-address value of 5 per hour is the founder's (DEC-016). The requester caps (20, 10, 20, 10) and global caps (500, 300, 200, 50) per hour for verification, password reset, notification and system messages are provisional and need real data.

## Configuration

All values are validated at startup and name the property that is wrong. Nothing names a domain (DEC-017).

| Property | Default | Notes |
|---|---|---|
| `buildloft.jobs.enabled` | true | Turns the worker and maintenance thread on |
| `buildloft.jobs.worker-threads` | 2 | 1 to 8, and must stay below the connection pool size |
| `buildloft.jobs.poll-interval` | 2s | One lightweight query per interval when idle. A finished job wakes the poller at once |
| `buildloft.jobs.lease` | 120s | Must be at least the SMTP timeouts plus 30 s when the provider is `smtp` |
| `buildloft.jobs.shutdown-grace` | 25s | Running jobs get this long to finish on shutdown |
| `buildloft.jobs.retry.*` | 1s floor, 30s base, 1h cap, 8 attempts | Full-jitter exponential backoff |
| `buildloft.jobs.retention.succeeded` / `.dead` | 7d / 30d | Deleted in batches of 5,000 every 10 minutes, at most 20 batches per run |
| `buildloft.jobs.alert.oldest-runnable-age` | 10m | Warning log and gauge |
| `buildloft.email.provider` | `none` | `none`, `log`, `smtp`, `recording` (tests). `log` and `recording` are refused in production |
| `buildloft.email.from-address`, `from-name` | none | Required for any provider other than `none` |
| `buildloft.email.link-base-url` | the public base URL | https in production |
| `buildloft.email.hash-secret` | none | Required in production, at least 32 bytes. Outside production a random one is created at startup, so counters reset on restart |
| `buildloft.email.smtp.*` | port 587, STARTTLS on, timeouts 5s, 10s, 10s | Credentials come from the environment or a secret store |
| `buildloft.email.retention.finished` | 14d | Finished message metadata |
| `buildloft.email.allowed-recipient-domains` | the list above | Ignored in production |

Environment variable names and placeholders are in `.env.example`.

## Failure handling

| Situation | Behavior |
|---|---|
| Handler throws a retryable or unclassified error | Retried with backoff, up to the attempt cap, then `DEAD` with a redacted error |
| Permanent error | `DEAD` at once. For email, a permanent provider rejection finishes the message `FAILED` and the job `SUCCEEDED` |
| Worker crashes or hangs | The lease expires and the job is claimed again. A watchdog interrupts a handler shortly before its lease ends |
| Job crashes the worker every time | Attempts are counted at claim, so a reaper moves it to `DEAD` instead of running it forever |
| Stale worker finishes late | Rejected: every state change requires the lease token |
| Shutdown | Stops claiming, waits for the grace period, interrupts the rest and returns their leases without counting an attempt |
| Provider down | The breaker opens and queued jobs wait without using attempts |
| Dead jobs | Kept 30 days. `JobQueue.requeue` (Java API only) moves a `DEAD` job back to `PENDING` with attempts reset |

## Local testing with Mailpit

See README.md. Mailpit is not started by default, binds `127.0.0.1` only (SMTP 1025, inbox 8025), uses the pinned image `axllent/mailpit:v1.35.1`, has its version check disabled and keeps at most 200 messages. The `mailpit` Spring profile uses a `.test` sender address and no credentials. The production guard refuses its host and the missing TLS. `MailpitEndToEndTest` starts its own Mailpit with Testcontainers and checks the envelope, the content, the header, the allow-list and idempotency.

## Why a custom queue and not db-scheduler (DEC-016 condition)

db-scheduler 17.3.0 was compared before implementation and a custom queue was kept. The margin was moderate, not large.

- db-scheduler has a Spring Boot 4 starter, dead-execution detection through heartbeats and transactional staging. Its retry backoff has no jitter.
- It deletes completed executions, so we would still write a layer for history, a `DEAD` state, requeue and 7 and 30 day retention.
- It defaults to Java serialization, which we do not want for stored payloads.
- Our requirements are narrow: one table, fixed workers, fencing tokens, privacy rules.

Switch rule: move to db-scheduler if recurring schedules, several nodes or measured load become requirements, or if our crash tests find defects we cannot fix cheaply. The code is small enough to replace: handlers implement one interface and enqueue through one interface.

## Measurements

Local laptop (Windows, PostgreSQL 18 in Docker, JDK 21). These are not capacity claims, not production figures and not measured on the target host (hosting validation is deferred, DEC-015).

| Measurement | Result | Source |
|---|---|---|
| Email enqueue including its own commit, 300 runs | p50 5.71 ms, p95 8.56 ms, p99 9.85 ms | earlier run of `EmailEnqueueTest`'s latency check; the test enforces a bound |
| Two workers, trivial jobs | 649 jobs/s (1,000 jobs in 1.54 s). Floor required: 50/s | earlier measured run; `JobWorkerConcurrencyTest` enforces the floor |
| Slowest claim while 100,000 rows were being purged | 6 to 7 ms | `JobCleanupTest` |
| Claim query plan at 100,000 rows | bitmap scan on `job_runnable`, 0.136 ms | `JobCleanupTest` |
| Idle poll at 100,000 rows | 0.023 ms | `JobCleanupTest` |
| Cleanup select, 5,000 rows | 1.19 ms through `job_finished` | `JobCleanupTest` |

The enqueue figures were measured in an earlier run in this session and not repeated after the later edits. The edits since do not touch the enqueue path, apart from a key check that refuses an `@`.

### Throttle queries at 100,000 rows (NFR-PERF-003)

Run with `EXPLAIN (ANALYZE, BUFFERS)` against a scratch database holding the V2 schema, then dropped. Warm means the second or third execution of the same statement. Cold first runs are listed where they were captured.

Steady state: 100,000 rows spread over 14 days, 300 of them in the last hour, hashes present only on rows under 24 hours old (what retention leaves).

| Query | Plan | Execution (warm) |
|---|---|---|
| Count per recipient | Index scan `email_throttle_recipient`, 2 buffers | 0.038 ms (cold first run 0.065 ms) |
| Count per requester | Index scan `email_throttle_requester`, 2 buffers | 0.030 ms (cold first run 0.051 ms) |
| Count global | Index scan `email_throttle_global`, 303 buffers, 288 rows | 0.455 ms (cold first run 2.27 ms) |

The recipient and requester probes matched no rows in that dataset, so they show the cost of an index lookup, not of counting five rows. The recipient count is bounded by the limit of 5 per hour, and the requester count by its cap of 10 or 20.

**Finding and fix.** A second dataset added 100,000 `THROTTLED` rows created within the last hour, which is what a flood against the throttle would write. With the original global index on all rows, the global count fell back to a parallel sequential scan: 22.8 to 26.8 ms per enqueue, and growing with the flood. The recipient and requester indexes were not affected, because `THROTTLED` rows carry no hashes. The global index was changed to a partial index on the statuses that are counted (`PENDING`, `SENT`, `FAILED`, `BLOCKED`). With it, the same query used a bitmap scan and took 0.37 to 0.48 ms, with the flood rows in the table. The partial index is 3.8 MB for the 200,000-row table. The change was made in `V2` before it was ever applied outside local and test databases (V2 is not pushed).

Not measured: behavior at millions of rows, concurrent load against the throttle queries, any query on the production host.

## Operating notes

- Run one application instance. The queue is designed to be safe with several (claims use `SKIP LOCKED` and leases, throttle counts are in the database), but the circuit breaker state is per instance, and nothing here has been tested with more than one node.
- Watch `buildloft.jobs.queue.depth{status=DEAD}`, `buildloft.jobs.oldest.runnable.age.seconds` and `buildloft.jobs.unhandled.depth`. A growing `unhandled` count means a job type has no handler in this build.
- Queue and email tables hold no address after a message finishes, but `email_message.idempotency_key` and `job.dedupe_key` live for 14 and 7 days. Callers must keep personal data out of keys. The service refuses keys containing `@`, and `EmailLogLeakTest` covers that. It cannot detect other personal data in a key.

## Known limits

- No real provider has been used. SMTP is tested against Mailpit only. Provider-specific behavior (rate limits, bounce handling, DKIM) is unverified and deferred with the domain.
- Delivery status callbacks, bounces and complaints are not handled.
- `RecordingEmailSender` is in the main source tree so later tasks can use it in tests. It is refused in production by the guard, but it is still shipped code.
- Crash recovery was tested by abandoning a lease. A real `kill -9` of the application process was not tested.
- No recurring (cron-like) jobs.
