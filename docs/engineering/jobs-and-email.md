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
| Throttle | Per message type: 5 per address per hour, plus per requester and global caps. Only accepted messages count, so a flood cannot extend a victim's lock-out. **Per-address and per-requester limits are exact under concurrency** (advisory locks, verified at 10, 25 and 50 simultaneous requests). **The global cap is soft**: it can be exceeded by up to (enqueue transactions open at once - 1), at most 9 with the default pool of 10. See "Concurrency behavior" below | `EmailService` |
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

**Finding and fix.** A second dataset added 100,000 `THROTTLED` rows created within the last hour, which is what a flood against the throttle would write. With the original global index on all rows, the global count fell back to a parallel sequential scan: 22.8 to 26.8 ms per enqueue, and growing with the flood. The recipient and requester indexes were not affected, because `THROTTLED` rows carry no hashes. The global index was changed to a partial index on the statuses that are counted (`PENDING`, `SENT`, `FAILED`, `BLOCKED`). With it, the same query used a bitmap scan and took 0.37 to 0.48 ms, with the flood rows in the table. The partial index is 3.8 MB for the 200,000-row table. The change was made in `V2` before V2 was first pushed (it was pushed with commit 6571a4f). **V2 is now pushed and immutable**: `PushedMigrationsTest` pins the SHA-256 of V1 and V2, so an edit fails in CI. Any change to these tables needs a new `V3` migration.

Not measured: behavior at millions of rows, any query on the production host. Concurrent behavior of the throttle is covered in "Concurrency behavior" below.

## Concurrency behavior (verified)

Founder review asked for the claim "the recipient limit is strict, requester and global limits overshoot by one or two" to be tested. It was wrong for the requester and global limits. This section replaces it. Test: `EmailConcurrencyMeasurementTest`, real PostgreSQL 18 in Testcontainers, the application's own `EmailService`, each request in its own transaction on its own connection, all released at the same instant, 5 runs per scenario with the worst run reported.

Configured limits for the test: 5 per address, 10 per requester, 20 global (per hour, one message class). "In flight" is how many enqueue transactions run at once. Production has at most one per pooled connection, so **10 in flight models the default pool**; 25 and 50 in flight are stress cases beyond it (the test pool was raised to 60 for them).

**Before the fix** (first run, no requester lock): worst accepted against the limit

| Limit | Requests / in flight | Limit | Accepted | Overshoot |
|---|---|---|---|---|
| Address | 10, 25, 50 | 5 | 5 | 0 (exact) |
| Requester | 10 / 10, edge case (9 of 10 already accepted) | 10 | 10 where 1 was allowed | 9 |
| Requester | 50 / 50 | 10 | 50 | 40 |
| Global | 10 / 10, edge case (19 of 20 accepted) | 20 | 10 where 1 was allowed | 9 |
| Global | 50 / 50 | 20 | 50 in an earlier run, 47 later | up to 30 |

**Root cause:** under PostgreSQL's default isolation level (READ COMMITTED) a transaction cannot see rows that other open transactions have inserted but not committed. Every request in the burst counted the same committed rows, saw room, and was accepted. Only the address limit was protected, by an advisory lock. The overshoot is bounded by the number of transactions open at the same time, not by "one or two".

**Change:** requests that share a requester now take a second advisory lock on the requester hash. Both locks are taken in ascending key order, so they can never wait on each other in a circle. The lock is held until the caller's transaction ends. Only requests from the same source wait for each other.

**After the fix** (`EmailConcurrencyMeasurementTest`, worst of 5 runs per row):

| Scenario | Requests / in flight | Limit | Allowed in burst | Accepted | Max overshoot | p50 / p95 / max ms | Max waiting locks |
|---|---|---|---|---|---|---|---|
| Address, none accepted yet | 50 / 10 | 5 | 5 | 5 | 0 | 39 / 61 / 69 | 9 |
| Address, 4 of 5 accepted | 50 / 50 | 5 | 1 | 1 | 0 | 117 / 202 / 208 | 47 |
| Requester, none accepted yet | 25 / 10 | 10 | 10 | 10 | **0** | 52 / 77 / 85 | 9 |
| Requester, 9 of 10 accepted | 50 / 10 | 10 | 1 | 1 | **0** | 45 / 54 / 59 | 9 |
| Requester, none accepted yet | 50 / 50 | 10 | 10 | 10 | **0** | 305 / 577 / 591 | 47 |
| Global, none accepted yet | 50 / 10 | 20 | 20 | 27 | 7 | 18 / 27 / 28 | 0 |
| Global, 19 of 20 accepted | 50 / 10 | 20 | 1 | 10 | 9 | 14 / 21 / 24 | 0 |
| Global, none accepted yet | 50 / 50 | 20 | 20 | 47 | 27 | 71 / 87 / 88 | 11 |
| Global, 19 of 20 accepted | 25 / 25 | 20 | 1 | 18 | 17 | 41 / 47 / 47 | 0 |
| Same idempotency key, same address | 50 / 50 | 1 | 1 | 1 (49 duplicates) | 0 | 63 / 111 / 115 | 47 |
| Same idempotency key, different addresses | 50 / 50 | 1 | 1 | 1 (49 duplicates) | 0 | 25 / 39 / 42 | 0 |

All 40 table rows (8 scenarios at 5 concurrency levels) are in the test output (`target/email-concurrency.md`). Summary of the whole run: **0 unexpected failures, 0 deadlocks** (PostgreSQL's own deadlock counter, read before and after each burst), address limit exact in every row, requester limit exact in every row, one message and one job for identical keys in every row, global overshoot never above (in flight - 1).

**Deadlock check:** `crossedAddressAndRequesterCombinationsNeverDeadlockAndKeepBothLimitsExact` sends 50 requests at once, 20 rounds, over 4 addresses and 4 requesters so both orders of every pair occur. 0 deadlocks. The test was checked to be able to fail: with the two locks taken in a random order instead of ascending order, it fails in round 1. (Two weaker mutations, a fixed order and an order chosen by key parity, did not fail because a consistent order cannot deadlock. They were discarded as evidence.)

**Database contention and latency:** requests that do not share an address or requester do not wait for each other (waiting locks 0 in the global rows). Requests that do share one queue behind the lock. With 10 in flight, p95 stays under 90 ms in every row. The worst case measured, 50 requests from one source all in flight, p95 577 ms. Only the requester who sends the burst sees that. Connections held by waiting requests are the cost: a burst from one source occupies up to (in flight) connections until the lock holders commit. Task 4 must therefore rate limit by network address before calling `enqueue`, and keep `enqueue` near the end of its transaction (RISK-027).

**Single-request latency** (300 sequential enqueues, each its own transaction, including commit, laptop): without a requester key p50 6.08 / p95 10.61 / p99 11.78 ms; with a requester key (two locks, three counts) p50 6.52 / p95 9.51 / p99 12.47 ms. The earlier figure (p95 8.56 ms) was from one run; these two are from a later run. Run-to-run spread is a few ms.

**Is the remaining global overshoot acceptable for the pilot?** Yes, on these grounds. The global cap exists to bound provider usage, not to protect a person. The overshoot cannot exceed the number of simultaneously open enqueue transactions minus one, which the connection pool caps at 9 with defaults, against production caps of 50 to 500 per hour. A requester or an address can never exceed its own limit, so no one can use the overshoot to flood a victim. If a provider bills per message or enforces its own hard cap, that cap is the backstop.

**Alternatives for an exact global cap** (not built; presented because the founder asked for the trade-offs):

| Option | Exact? | Cost |
|---|---|---|
| Advisory lock per message class on every enqueue | Yes | Every enqueue of a class waits for the one before it until its transaction commits. Sign-up transactions that hash a password for about 100 ms would serialize at roughly 10 per second per class, and a slow caller transaction stalls everyone |
| Counter row updated with `UPDATE ... WHERE count < limit` | Yes | Same serialization through the row lock, plus a reset job and another table |
| SERIALIZABLE isolation with retry | Yes | Aborts and retries under load for every caller of the database, a much wider change |
| Count again after the insert | No | READ COMMITTED still hides other open transactions, so it does not help |
| Keep the soft cap, rely on the provider's own cap | No, bounded | Nothing to build. Chosen for the pilot |

Revisit when the pilot shows the global cap being reached in normal use, when a provider bills per message, or when sign-ups need the cap as a guarantee. None of these needs a design change before then.

### When to recompute the global overshoot bound

The soft global cap was accepted for the pilot (DEC-023) on the condition that its assumptions stay documented. The bound "at most (enqueue transactions open at once - 1)" depends on three things. Recompute it, and rerun `EmailConcurrencyMeasurementTest`, when any of them changes:

| Assumption | Today | A change that triggers a recompute |
|---|---|---|
| Database connection pool size | Hikari default, 10 | Any `spring.datasource.hikari.maximum-pool-size` change |
| Application instances | 1 | A second instance or a rolling deploy that overlaps two (the bound becomes the sum of both pools) |
| How long an `enqueue` transaction stays open | Short: Task 4 hashes passwords before opening the transaction and calls `enqueue` last | Any caller that calls `enqueue` early in a long transaction, or holds the transaction open across slow work (hashing, network calls, file access) |

Bound with these values: 9 messages above the cap. With a pool of 20 and two instances it would be 39.

**Rules for callers** that follow from this: keep one `enqueue` per transaction where possible, because every lock is held until the transaction ends and two transactions that take locks in opposite orders across several `enqueue` calls could still deadlock. Do the enqueue last, after the slow work.

## Idempotency lookup: normal and exceptional path

Normal path: the key is looked up once, under the address lock, then the limits are counted and the message and job are inserted.

Exceptional path: the same key can reach two transactions that hold different locks (a different address or requester), so the first lookup misses a row that another open transaction will commit. The INSERT of the second transaction waits for the first, finds the key taken, does nothing, and the key is looked up a second time. The caller gets `DUPLICATE` and the first transaction's message id. `EmailIdempotencyConflictTest` forces this ordering deterministically (confirmed through PostgreSQL's lock table that the second transaction is waiting on the first) and covers both outcomes: first commits, so one message and one job and the second gets `DUPLICATE`; first rolls back, so the second becomes the message. The unique key and `ON CONFLICT DO NOTHING` are the real guard; the lookup is only the fast path. Under bursts of 10, 25 and 50 identical keys the result is one message and one job in every run.

Whether three logical limits need three queries: they do not. Three indexed COUNTs take about 0.03 to 0.5 ms each (see below), a few percent of the 6 to 10 ms enqueue, so merging them into one statement was not done. The requirement says three limits, not three queries.

## Failure recovery: evidence

| Case | Proven by |
|---|---|
| Expired worker lease: job taken again | `JobRecoveryTest.aJobAbandonedByACrashedWorkerCompletesAfterItsLeaseExpires` |
| Abandoned job that keeps crashing workers ends DEAD, never rerun | `JobRecoveryTest.aJobThatCrashesTheWorkerEveryTimeEndsDeadAndIsNeverRunAgain`, `JobRepositoryTest.aJobWhoseLeaseExpiredAfterItsLastAttemptIsParkedNotRunAgain` |
| Stale worker completion rejected | `JobRecoveryTest.aStaleWorkersLateResultIsRejectedAndTheCurrentHolderWins`, `JobRepositoryTest.aStaleWorkerCannotChangeAJobThatAnotherWorkerNowHolds` |
| Duplicate processing | Within one process: `JobWorkerConcurrencyTest` (2,000 jobs, each once), `SendEmailHandlerTest.runningTheSameJobTwiceSendsOnce`. Across a kill: `ProcessKillRecoveryTest` (the one documented duplicate) |
| Retry exhaustion | `JobWorkerTest.anUnclassifiedFailureRetriesWithBackoffAndEndsDeadAtTheAttemptCap`, `SendEmailHandlerTest.whenRetriesRunOutTheJobIsDeadAndTheMessageIsFailedAndScrubbed` |
| Transaction rollback | `JobQueueTest.rolledBackTransactionLeavesNoJob`, `EmailEnqueueTest.aRolledBackTransactionLeavesNoMessageAndNoJob`, `EmailIdempotencyConflictTest` (first rolls back) |
| Sensitive data removal | `EmailRetentionTest` (every finish path, the database constraint, stuck PENDING, hashes after 24 h), `EmailLogLeakTest` |

**Real process kill** (`ProcessKillRecoveryTest`). The test starts a second copy of the real application (`KillTestChild`) as an operating system process with the real worker, real send handler and the same throwaway PostgreSQL container, with a provider stand-in that writes each accepted message id to a file and then hangs. As soon as the provider stand-in has accepted a message, the test kills the process with `destroyForcibly` (no shutdown hooks, no chance to release a lease). It then checks that the job is still RUNNING under a dead lease and the message still PENDING, starts a second child process, and waits. Result: all 3 messages SENT, all 3 jobs SUCCEEDED, 0 DEAD, address and parameters removed from all 3, the interrupted job at attempt 2, and **the interrupted message accepted twice (before the kill and after the restart)**. That is the documented at-least-once duplicate window, now observed rather than argued. Only the two processes the test started are touched; the data is the test's own container. Elapsed 31 s with a 6 s lease.

Not covered by this test: a kill at an arbitrary instruction (the kill happens while the send is in flight, which is the interesting moment), a kill of the database, a power loss, a kill during a Flyway migration.

## Deferred validation checkpoints

| Not yet validated | Why deferred | Checkpoint |
|---|---|---|
| A real email provider (rate limits, bounces, greylisting, TLS, authentication) | No sending domain or provider yet (DEC-016, DEC-017) | The task that introduces real delivery: a staging send test with a seed address list before any user email (RISK-028) |
| More than one application instance (circuit breaker state per instance, claims and leases across nodes, advisory locks across nodes) | No second host and no hosting trial (DEC-015) | Hosting validation milestone, Tasks 8 and 9 (DEC-022). Add a two-instance run of the concurrency and kill tests |
| Load beyond 2,000 jobs and any figure on the production host | Same | Hosting validation milestone |
| Exact global email cap | Not needed for the pilot (see above) | Pilot review, or earlier if a provider bills per message |
| Real-user behavior of the throttle caps | Provisional numbers | Pilot |

## Operating notes

- Run one application instance. The queue is designed to be safe with several (claims use `SKIP LOCKED` and leases, throttle counts are in the database), but the circuit breaker state is per instance, and nothing here has been tested with more than one node.
- Watch `buildloft.jobs.queue.depth{status=DEAD}`, `buildloft.jobs.oldest.runnable.age.seconds` and `buildloft.jobs.unhandled.depth`. A growing `unhandled` count means a job type has no handler in this build.
- Queue and email tables hold no address after a message finishes, but `email_message.idempotency_key` and `job.dedupe_key` live for 14 and 7 days. Callers must keep personal data out of keys. The service refuses keys containing `@`, and `EmailLogLeakTest` covers that. It cannot detect other personal data in a key.

## Known limits

- No real provider has been used. SMTP is tested against Mailpit only. Provider-specific behavior (rate limits, bounce handling, DKIM) is unverified and deferred with the domain.
- Delivery status callbacks, bounces and complaints are not handled.
- `RecordingEmailSender` is in the main source tree so later tasks can use it in tests. It is refused in production by the guard, but it is still shipped code.
- Crash recovery was tested by abandoning a lease and by killing a real child process mid-send (`ProcessKillRecoveryTest`). Not tested: a kill of the database, power loss, a kill during a migration.
- No recurring (cron-like) jobs.
