# Design: email and background jobs infrastructure (Task 3)

Status: PROPOSED, awaiting founder approval together with [requirements.md](requirements.md) (DEC-003). Nothing is implemented. Requirement IDs (FR-, NFR-, SEC-, OBS-) refer to that file.

## Overview

Build a small job queue inside the existing PostgreSQL database and an email layer on top of it. Feature code enqueues work in its own database transaction. A bounded pool of worker threads in the same Spring Boot process claims jobs with `FOR UPDATE SKIP LOCKED`, runs them outside any transaction, and records the result. Email is one job type. A provider interface hides the sender: a recording fake in tests, a logging sink and a local mail catcher (Mailpit) in development, SMTP for a real provider later.

No Kafka, RabbitMQ, Redis or separate worker process. No real email is sent anywhere in this task.

## Architecture

```
 request thread                         worker threads (bounded, same JVM)
 ┌───────────────────────────┐          ┌─────────────────────────────────────┐
 │ feature code              │          │ poller: every N ms, if free slots   │
 │  BEGIN                    │          │  1. claim batch (SKIP LOCKED, lease) │
 │   business change         │          │  2. COMMIT (connection released)     │
 │   EmailService.enqueue ───┼─ INSERT ─┤  3. run handler (no transaction)     │
 │     email_message + job   │  job     │  4. complete / retry / dead          │
 │  COMMIT                   │          │     (short transaction, lease token) │
 └───────────────────────────┘          └──────────────┬──────────────────────┘
                                                       │ SendEmailHandler
                                                       ▼
                         RecipientPolicy → EmailSender (fake | log | SMTP) → provider
                         cleanup scheduler: bounded batch deletes, metrics, health
```

Package by feature, per the tech baseline: `app.buildloft.jobs` (queue, worker, handlers registry, cleanup, metrics) and `app.buildloft.email` (messages, policy, senders, templates, handler). `email` depends on `jobs`; `jobs` knows nothing about email.

## 3. Alternatives considered

### 3.1 Queue technology

| Option | For | Against | Verdict |
|---|---|---|---|
| **PostgreSQL table, own minimal implementation** | Atomic with business writes (outbox). No new infrastructure. Exactly the shape in the tech baseline (leases, capped retries, bounded workers). About 400 lines, fully testable on real PostgreSQL. | We own the edge cases. | **Recommended** |
| db-scheduler 17.3.0 (Maven Central) | Mature, PostgreSQL-backed, clustered, recurring tasks, heartbeats | A second schema and API surface to learn; opinionated about scheduling; less control over payload scrubbing and error redaction; one more dependency to track | Fallback if we later need cron-style recurring jobs or several nodes |
| JobRunr 9.1.1 | Dashboard, retries | Heavier, more moving parts; dashboard is an extra attack surface; licensing tiers for some features (verify) | Rejected for the pilot |
| Spring `@Async` plus `@Scheduled` | Trivial | Not durable: a restart loses work; no retries; no atomicity with the business change | Rejected |
| Kafka, RabbitMQ, Redis, SQS | Scale, features | New infrastructure and failure modes for tens of messages a day; no atomicity with PostgreSQL; forbidden without an ADR (tech baseline) | Rejected; no measured need |

**Challenge to the baseline:** "build it ourselves" is only right while the requirements stay this small. The decision rule: if we need recurring schedules, multiple application nodes or hundreds of jobs per second, switch to db-scheduler rather than growing our own. The `JobQueue` interface keeps handlers independent of the implementation, so the switch is local.

### 3.2 How a worker takes a job

| Option | Verdict |
|---|---|
| `SELECT … FOR UPDATE SKIP LOCKED` in a short transaction that also sets a lease | **Chosen.** Safe with several workers or nodes; standard PostgreSQL pattern. |
| Advisory locks | Rejected: held for the whole run and tied to a connection; harder to reason about, costs a connection per running job. |
| Optimistic `UPDATE … WHERE status='PENDING'` loops | Rejected: wasted retries under contention; no ordering guarantee. |
| `LISTEN/NOTIFY` to wake workers | Not needed. An empty poll costs 0.06 ms (measured below), so a 2 s poll interval is cheap. Revisit only if sub-second delivery becomes a requirement. |

### 3.3 Where the lease lives

The lease is `locked_until` plus a random `lease_token`, set at claim time using the **database clock** (`now()`), never the application clock (FR-JOB-004). Completing, retrying or failing a job requires the matching token. A worker whose lease expired (it hung, then woke) cannot overwrite the result of the worker that took the job over.

## Data Models

One Flyway migration, `V2__jobs_and_email.sql`.

```sql
CREATE TABLE job (
  id            bigserial PRIMARY KEY,
  type          text        NOT NULL CHECK (type ~ '^[a-z][a-z0-9._-]{0,62}$'),
  dedupe_key    text,
  payload       jsonb       NOT NULL DEFAULT '{}',          -- no secrets longer than needed, see section 8
  status        text        NOT NULL DEFAULT 'PENDING'
                CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','DEAD')),
  run_at        timestamptz NOT NULL DEFAULT now(),
  attempts      int         NOT NULL DEFAULT 0,
  max_attempts  int         NOT NULL CHECK (max_attempts BETWEEN 1 AND 20),
  locked_until  timestamptz,
  lease_token   uuid,
  last_error    text,                                       -- redacted, at most 500 characters
  created_at    timestamptz NOT NULL DEFAULT now(),
  finished_at   timestamptz,
  CONSTRAINT job_running_has_lease CHECK (status <> 'RUNNING' OR (locked_until IS NOT NULL AND lease_token IS NOT NULL)),
  CONSTRAINT job_finished_has_time CHECK (status NOT IN ('SUCCEEDED','DEAD') OR finished_at IS NOT NULL)
);
CREATE UNIQUE INDEX job_dedupe ON job (type, dedupe_key) WHERE dedupe_key IS NOT NULL;
CREATE INDEX job_runnable ON job (run_at, id) WHERE status IN ('PENDING','RUNNING');
CREATE INDEX job_finished ON job (finished_at) WHERE status IN ('SUCCEEDED','DEAD');

CREATE TABLE email_message (
  id               bigserial PRIMARY KEY,
  idempotency_key  text        NOT NULL UNIQUE,
  category         text        NOT NULL CHECK (category IN ('SECURITY','NOTIFICATION')),
  template         text        NOT NULL,
  recipient        text,                                    -- NULL after the message is terminal (section 8)
  recipient_hash   bytea       NOT NULL,                    -- HMAC-SHA256 of the normalized address, for throttling
  params           jsonb,                                   -- NULL after the message is terminal
  status           text        NOT NULL DEFAULT 'PENDING'
                   CHECK (status IN ('PENDING','SENT','FAILED','BLOCKED','THROTTLED','SUPPRESSED')),
  provider_message_id text,
  created_at       timestamptz NOT NULL DEFAULT now(),
  finished_at      timestamptz
);
CREATE INDEX email_throttle ON email_message (recipient_hash, created_at);
CREATE INDEX email_finished ON email_message (finished_at) WHERE finished_at IS NOT NULL;
```

The `job_runnable` partial index is justified by a measurement on PostgreSQL 18 with 100,000 finished rows and 250 pending rows:

| Claim query (`ORDER BY run_at, id LIMIT 10 FOR UPDATE SKIP LOCKED`) | Plan | Execution time | Buffers |
|---|---|---|---|
| Without a dedicated index | sequential scan, 100,200 rows removed by filter | 12.8 ms | 1,044 |
| With `job_runnable` | index scan | **0.24 ms** | 12 |
| Empty poll (nothing runnable), with the index | index scan | **0.06 ms** | 5 |

Cleanup deletes must find ids through the index and delete by primary key (`DELETE … WHERE id = ANY(ARRAY(SELECT id … LIMIT 5000))`), not through a join: the first draft (`id IN (subquery)`) chose a hash join with a full table scan (28.6 ms for 5,000 rows on 100,000). Both findings are scratch-database measurements on one laptop and will be re-checked with `EXPLAIN ANALYZE` in the implementation (NFR-JOB-003).

`recipient_hash` is an HMAC with a server-side secret, so the throttle window can still be counted after the plaintext address has been removed, without keeping a reversible address list.

## Components and Interfaces

### 5. Job lifecycle

```
            enqueue                 claim (attempts+1)        success
 (none) ───────────────▶ PENDING ───────────────────▶ RUNNING ───────────▶ SUCCEEDED ─▶ purge
                           ▲  ▲                         │  │
          operator requeue │  │ retryable error, delay  │  │ permanent error, or attempts exhausted
                           │  └─────────────────────────┘  ▼
                           └──────────────────────────── DEAD ─▶ purge (longer retention)
        lease expired (worker crash or hang): RUNNING is claimable again; the claim counts as an attempt
```

#### 5.1 Claim

One short transaction per poll:

```sql
WITH picked AS (
  SELECT id FROM job
   WHERE status IN ('PENDING','RUNNING') AND run_at <= now()
     AND (locked_until IS NULL OR locked_until < now())
   ORDER BY run_at, id
   LIMIT :free_slots
   FOR UPDATE SKIP LOCKED)
UPDATE job j SET status = 'RUNNING', attempts = attempts + 1,
       locked_until = now() + :lease, lease_token = gen_random_uuid()
  FROM picked WHERE j.id = picked.id
RETURNING j.id, j.type, j.payload, j.attempts, j.max_attempts, j.lease_token;
```

`attempts` increases on claim, so a job that crashes the JVM every time still reaches `max_attempts` instead of looping forever (FR-JOB-005). A claimed job whose attempts are already at the maximum is moved to DEAD at claim time without running (poison job protection).

The batch size never exceeds the number of free worker slots, so claimed jobs do not wait in memory while their leases tick.

#### 5.2 Run, then record

The handler runs on a worker thread with no open transaction and no held connection (NFR-JOB-004). Completion is one statement guarded by the lease token; zero rows updated means the lease was lost and the result is discarded and logged:

```sql
UPDATE job SET status='SUCCEEDED', finished_at=now(), locked_until=NULL, lease_token=NULL, payload='{}'
 WHERE id=:id AND lease_token=:token;
```

Retry sets `status='PENDING'`, `run_at = now() + delay`, clears the lease, stores the redacted error. Terminal failure sets `DEAD`.

#### 5.3 Backoff (FR-JOB-006)

Full jitter: `delay = random(0, min(cap, base × 2^(attempt−1)))`. Defaults: base 30 s, cap 1 h, 8 attempts for email. Full jitter prevents synchronized retries after a provider outage. Parameters are validated configuration, and the random source is injectable so tests are deterministic.

#### 5.4 Handlers and errors

```java
interface JobHandler { String type(); void handle(JobContext ctx) throws Exception; }  // ctx: id, attempt, payload
class RetryableJobException extends RuntimeException {}   // network, timeout, 4xx temporary
class PermanentJobException extends RuntimeException {}   // invalid address, template error
class JobDeferredException extends RuntimeException { Duration delay; }   // not tried; attempt is given back
```

`JobDeferredException(delay)` reschedules the job without counting the attempt (used only when we deliberately did not try, for example while the circuit breaker is open). Any other exception counts as retryable (fail safe toward retrying, capped by attempts). Payload deserialization failure is permanent. A job type with no handler is left untouched and counted in a metric (FR-JOB-010).

#### 5.5 Worker pool and shutdown

A `ThreadPoolExecutor` with a fixed size (default 2, maximum 8) and a bounded queue of the same size; the poller only claims as many jobs as there are free slots. Spring lifecycle hooks (`SmartLifecycle`) start the poller after the context is ready and stop it first on shutdown: stop claiming, wait up to `shutdown-grace` (default 25 s, below the platform's kill timeout), then release leases of unfinished jobs (set `locked_until = now()`, keep `attempts`) so another run picks them up immediately (FR-JOB-009).

Connection budget: Hikari's default pool is 10. Workers use a connection for milliseconds per job, twice. Two workers plus the poller cannot starve web requests, and a test asserts that the sum of worker threads and a documented web allowance stays under the pool size.

### 6. Email design

#### 6.1 Enqueue path (FR-MAIL-001, 004, 006, 007, 008)

`EmailService.enqueue(EmailRequest)` is called inside the feature's transaction (`Propagation.MANDATORY`, so it cannot be called without one, which would break atomicity):

1. Validate the address with a strict parser and reject any CR, LF or NUL in address, subject-bearing params and headers.
2. If the category is NOTIFICATION and the email feature flag is off: insert the row as SUPPRESSED, no job.
3. Throttle: count rows with the same `recipient_hash` in the last hour; at or above the limit, insert as THROTTLED, no job. (Default limit 5 an hour; verification and reset emails for one address should not exceed it, and abuse stops here.)
4. Insert `email_message` with the idempotency key (`ON CONFLICT DO NOTHING`; the existing message id is returned) and the `job` row (`type = 'email.send'`, `dedupe_key = idempotency_key`, payload `{ "messageId": … }` only).

Everything is two INSERTs and one indexed COUNT in the caller's transaction; the provider is never contacted. Cost is measured in NFR-JOB-001.

#### 6.2 Send path (FR-MAIL-002, 003, 005, 009, 010)

`SendEmailHandler` loads the message by id and then, with no transaction open:

1. If the message is already terminal, return success (idempotent re-run).
2. `RecipientPolicy` decides: in PRODUCTION every valid address is allowed; elsewhere only addresses on the allow list (default `*.test`, `example.com`, `example.org`, `example.net`, `localhost`, plus Mailpit's own domain list from configuration). A disallowed address becomes BLOCKED, the job succeeds, nothing is sent (FR-MAIL-003).
3. If the circuit breaker is open, throw `JobDeferredException` with the remaining pause as the delay. The provider is not contacted and the attempt is given back (section 5.4), so a long outage cannot exhaust the retries of every queued message.
4. Render the template to text and HTML (escaped values only).
5. Call `EmailSender.send(message)` with connect, read and write timeouts from configuration.
6. Record the result in a short transaction: SENT with provider id, or FAILED for a permanent rejection (SMTP 5xx), then scrub `recipient` and `params` (SEC-MAIL-002). A temporary failure (SMTP 4xx, timeout, connection error) becomes `RetryableJobException`.

#### 6.3 Duplicate prevention, honestly

- **Same logical message enqueued twice:** impossible, enforced by the unique `idempotency_key` (FR-MAIL-004).
- **Worker crashes before sending:** the lease expires, the job runs again, one email goes out.
- **Worker crashes after the provider accepted but before we recorded SENT:** the retry sends again. This window exists in every at-least-once system and cannot be closed without provider support. Mitigations: a deterministic `Message-ID` header derived from the message id (some providers deduplicate on it; not assumed); a provider that supports idempotency keys can be passed the same key (decided when a provider is chosen); the window is a few milliseconds around one call. Verification and reset emails are designed so a duplicate is harmless (the newest token replaces the old one, per Task 4). Notification emails can tolerate a rare duplicate.

#### 6.4 Circuit breaker (FR-MAIL-010)

An in-memory state per `EmailSender`: after `failure-threshold` consecutive temporary failures (default 5) the breaker opens for `open-duration` (default 5 minutes); while open, the handler reschedules jobs without calling the provider and without burning their attempts (attempts only increase when the provider is actually tried). It closes after one successful probe. State is per process, which is correct for one node. Exposed as a gauge.

#### 6.5 Provider interface and implementations (FR-MAIL-002)

```java
interface EmailSender { SendResult send(OutgoingEmail email) throws EmailSendException; }   // PermanentRejection | TemporaryFailure
```

| Implementation | Used in | Behavior |
|---|---|---|
| `RecordingEmailSender` | unit and integration tests | keeps messages in memory; can be told to fail or delay |
| `LoggingEmailSender` | development (`provider=log`) | logs message id, template and masked domain only; never body or full address; refused in production (SEC-MAIL-008) |
| `SmtpEmailSender` | development with Mailpit; a real provider later | Jakarta Mail through `spring-boot-starter-mail`; STARTTLS required unless host is localhost; credentials from environment variables; timeouts mandatory |
| none (`provider=none`) | default | sends nothing, records the message as SUPPRESSED; the safe default if nothing is configured (SEC-MAIL-005) |

A provider-specific HTTP API sender can be added later behind the same interface. SMTP first keeps the choice of paid provider open: most (Amazon SES, Brevo, Postmark, Resend and others) offer SMTP. Prices and terms are not evaluated here; no provider account is created.

#### 6.6 Local mail testing (FR-MAIL-011)

`docker-compose.yml` gains a `mailpit` service under a compose profile (`docker compose --profile mail up -d mailpit`), image `axllent/mailpit:v1.35.1` (tag verified on Docker Hub today), SMTP on 127.0.0.1:1025 and web UI on 127.0.0.1:8025, both loopback-only, no outbound relay. Messages stay inside the container.

Integration tests use Testcontainers with the same Mailpit image and read the received message through Mailpit's HTTP API, so the SMTP path is tested for real without new test libraries. GreenMail 2.1.18 (in-process SMTP) is the alternative; its compatibility with Spring Boot 4 and Jakarta Mail was not verified and it adds a dependency, so it is a fallback only.

#### 6.7 Templates

Templates are Java classes registered by id, each producing subject, text and HTML from a typed parameter record. Values are HTML-escaped by one helper; no template engine is added. Task 3 ships one template, `system.test`, used to exercise the pipeline. Verification and reset templates belong to Task 4. Sending domain, SPF, DKIM and DMARC need a domain name and are blocked on the open brand and domain decision; they are required before any real delivery and are listed in the open decisions.

## 7. Configuration (validated at startup, no hard-coded values)

`buildloft.jobs.*` and `buildloft.email.*`, bound and validated like the existing properties record; invalid values stop startup.

| Key | Default | Rule |
|---|---|---|
| `jobs.enabled` | `true` | false disables the poller (useful in tests and one-off tasks) |
| `jobs.worker-threads` | 2 | 1 to 8 |
| `jobs.poll-interval` | 2 s | 100 ms to 60 s |
| `jobs.lease` | 120 s | greater than the longest handler timeout plus 30 s |
| `jobs.shutdown-grace` | 25 s | 0 to 120 s |
| `jobs.retry.base-delay` / `max-delay` / `max-attempts` | 30 s / 1 h / 8 | max-attempts 1 to 20 |
| `jobs.retention.succeeded` / `dead` | 7 days / 30 days | at least 1 day |
| `jobs.retention.batch-size` | 5,000 | 100 to 50,000 |
| `jobs.alert.oldest-runnable-age` | 10 min | warns when exceeded |
| `email.provider` | `none` | `none`, `log`, `smtp`, plus `recording` in tests only |
| `email.smtp.host`, `port`, `username`, `password` | none | required when provider is `smtp`; password only from environment |
| `email.smtp.connect-timeout` / `read-timeout` / `write-timeout` | 5 s / 10 s / 10 s | required, bounded |
| `email.from` | none | required when provider is not `none`; must be a valid address |
| `email.allowed-recipient-domains` | test-only domains | production ignores it, every other environment enforces it |
| `email.recipient-hourly-limit` | 5 | 1 to 100 |
| `email.hash-secret` | none | required, at least 32 bytes, from the environment |
| `email.retention.terminal` | 14 days | at least 1 day |
| `email.breaker.failure-threshold` / `open-duration` | 5 / 5 min | |

Production refuses to start with provider `log`, with a missing `hash-secret`, or with `smtp` and no TLS (SEC-MAIL-008). `.env.example` gains placeholders only.

## 8. Sensitive data handling

| Data | Where it exists | Protection |
|---|---|---|
| Recipient address | `email_message.recipient` while PENDING | Removed (set NULL) when the message reaches a terminal state. Never logged. Metrics have no address labels. Logs show the message id and, at most, the domain. |
| Template parameters (a verification link or token) | `email_message.params` while PENDING | Removed at terminal state. The identity module stores only a hash of the token (Task 4), so the database never keeps a usable token beyond the send. |
| Throttle history | `recipient_hash` | HMAC with a secret kept outside the database; not reversible to an address without the secret. |
| Provider error text | `job.last_error` | Redacted (addresses, long tokens) and cut to 500 characters. |
| SMTP password | environment | Never in Git, logs, fixtures or `.env.example`. |
| Job payload | `job.payload` | Contains ids only. Handlers must not put personal data in it; a unit test for the email handler asserts the payload holds only `messageId`. |

Account deletion (Task 16) must delete or anonymize `email_message` rows for the user; the schema stores no user id yet, so the identity task will add the link it needs. Retention purge removes terminal rows after 14 days regardless.

## 9. Observability (OBS-001 to OBS-003)

Micrometer meters, no personal data in tags: `buildloft.jobs.enqueued{type}`, `.started`, `.succeeded`, `.retried`, `.dead`, `.unhandled{type}`; timers `.claim.duration` and `.run.duration{type}`; gauges `.queue.depth{status}` and `.oldest.runnable.age.seconds`; `buildloft.email.outcome{outcome}`; `buildloft.email.breaker.open`. Log lines are structured with `jobId`, `type`, `attempt`, `outcome`. WARN on retry, ERROR on DEAD. The Actuator currently exposes only `health`; metrics stay internal until the operations task decides how to export them. A health indicator reports DOWN only if the poller thread has died; queue backlog is a metric and a warning, not a health failure, so a provider outage does not take the site out of rotation.

## Error Handling

| Failure | Behavior |
|---|---|
| Handler throws | Retry with backoff up to the cap, then DEAD with redacted error |
| Handler hangs | Lease expires, another claim retries it; the old worker's late result is rejected by the lease token |
| JVM killed mid-job | Same as above; the claim already counted an attempt |
| Database down during claim | Poller catches, logs at WARN with backoff on the poll interval, no tight loop |
| Database down during completion | The job stays RUNNING and is retried after the lease; handlers are idempotent |
| Two nodes | `SKIP LOCKED` and lease tokens keep claims disjoint |
| Clock skew | All timing uses the database clock |
| Poison payload | Permanent error, DEAD at once |
| Provider down for hours | Circuit breaker pauses sending; jobs wait without burning attempts; resumes by itself |
| Provider accepts then connection drops | Retry may duplicate (6.3), documented |
| Queue full of failing jobs | Backoff moves them out of the way; other jobs keep flowing; the runnable index keeps claims at 0.24 ms |
| Restart during a retry wait | `run_at` is persisted; nothing is lost |
| Misconfiguration | Startup fails with named properties |

## Testing Strategy

Against real PostgreSQL through Testcontainers; no mocks for persistence.

| Requirement | Test |
|---|---|
| FR-JOB-001 | Roll back the caller's transaction: no job. Commit: one job. |
| FR-JOB-002 | 32 threads enqueue the same key: one row. |
| FR-JOB-003, 004 | 8 workers, 2,000 jobs: every job finished exactly once; maximum concurrency never above the configured size. |
| FR-JOB-005 | Simulated crash after claim: job completes after the lease; always-crashing handler ends DEAD at max attempts. |
| FR-JOB-006 | Deterministic random source: delay within bounds for each attempt; none after the last. |
| FR-JOB-007, 008 | Permanent error goes DEAD; requeue resets it. |
| FR-JOB-009 | Shutdown test leaves no job locked. |
| FR-JOB-011 | 100,000 old rows purged in batches while claims continue; plan uses the index. |
| FR-MAIL-001 | Provider delaying 2 s: enqueue latency measured (p95 reported). |
| FR-MAIL-003 | In non-production, a non-allowed domain is BLOCKED and the Mailpit container receives nothing. |
| FR-MAIL-004, 005 | Duplicate key creates one message; crash after send in a test sender produces the documented second send, and the test names it. |
| FR-MAIL-006 | Flag off: NOTIFICATION suppressed, SECURITY sent. |
| FR-MAIL-007 | Address and header injection attempts are rejected (CR, LF, NUL, oversize, multiple addresses). |
| FR-MAIL-008 | The sixth message in an hour is THROTTLED. |
| FR-MAIL-009, 010 | 5xx fails permanently; 4xx retries; breaker opens, pauses and recovers. |
| SEC-MAIL-001 to 003 | Capture all log output during a full send and assert it contains no address, token or body; assert `recipient` and `params` are NULL after SENT and after FAILED; error text redaction unit tests. |
| SEC-MAIL-005, 008 | Startup tests: production with `log` or without secret fails; no provider means nothing sent. |
| NFR-JOB-001 to 004 | Measured and reported: enqueue p95, jobs per second with 2 workers, `EXPLAIN ANALYZE` of claim and cleanup at 100,000 rows, connection usage under load. |
| End to end | Application against Mailpit: send `system.test`, read it through Mailpit's API. |

Tests that need Mailpit use Testcontainers, so they run in CI as well; the first image pull is slower. No test contacts an external service.

## 12. Proposed task breakdown (tasks.md is written after approval)

1. `V2` migration, `job` repository, enqueue with dedupe, claim and complete with lease tokens (DB tests first).
2. Worker pool, poller lifecycle, graceful shutdown, configuration properties and startup validation.
3. Retry policy with jitter, DEAD handling, requeue, sanitized errors.
4. Metrics, logs, health indicator, cleanup scheduler, retention.
5. Email model, address validation, throttle, suppression, enqueue service.
6. Sender interface, recording, logging, SMTP and none implementations, recipient policy.
7. Send handler, circuit breaker, scrub on terminal state.
8. Mailpit compose profile, Testcontainers end-to-end test, `.env.example`, README.
9. Measurements, security tests, documentation, decision log, risk register, roadmap and progress.

Each task runs its own tests before the next starts. The report after task 9 lists passed, failed and unexecuted checks.

## 13. Decisions needed from the founder

1. **Approve the queue approach (section 3.1)**, or choose db-scheduler instead.
2. **Retention defaults:** 7 days for succeeded jobs, 30 for dead jobs, 14 for terminal email rows. Shorter is better for privacy; longer helps debugging.
3. **Per-address limit:** 5 emails an hour. Too low blocks legitimate resend clicks; too high lets an attacker use us to annoy someone.
4. **Default provider setting `none`:** sending is off until you configure something. Confirm that is what you want for staging.
5. **Sending domain:** needed for the `From` address and for SPF, DKIM and DMARC before any real email. It depends on the open brand and domain question.
6. **A real email provider:** not chosen and not needed until Task 4 is tested end to end with real delivery. Evaluating prices and terms is a separate step that needs your approval.
7. **Mailpit as the local mail catcher** (a new container image, loopback only, started only on request).

## 14. Risks

| Risk | Mitigation |
|---|---|
| Duplicate email in the crash window | Documented; harmless for verification and reset; deterministic Message-ID |
| Personal data left in tables or logs | Scrub on terminal state, retention purge, log-capture test |
| Accidental real delivery from staging | Allow list outside production, provider defaults to `none`, no credentials in the repository |
| Own queue has an edge-case bug | Real-PostgreSQL concurrency and crash tests; fallback to db-scheduler is local to the `JobQueue` interface |
| Table growth | Retention purge in bounded batches; index on `finished_at`; measured |
| Sending domain not ready | Local and Mailpit testing only until the domain decision |
| Email flood used against a victim | Per-address limit now; per-IP and per-account limits are Task 4's rate limiting |

## Correctness Properties

Invariants the tests must hold under any interleaving of workers, crashes and retries.

### Property 1: Atomic enqueue

A job exists if and only if the transaction that enqueued it committed. **Validates: Requirements FR-JOB-001**

### Property 2: At most one live lease

At any instant a job has at most one worker holding a valid lease, and a worker whose lease expired cannot change the job's state. **Validates: Requirements FR-JOB-004, FR-JOB-005**

### Property 3: No lost job

Every committed job eventually reaches SUCCEEDED or DEAD, or is still PENDING or RUNNING with a future lease or run time; no state transition drops a job. **Validates: Requirements FR-JOB-005, FR-JOB-007, NFR-JOB-005**

### Property 4: Bounded attempts

The number of handler invocations per job never exceeds `max-attempts`, including attempts cut short by a crash; a deliberate deferral does not add an attempt. **Validates: Requirements FR-JOB-005, FR-JOB-006, FR-MAIL-010**

### Property 5: Bounded delay

Every retry delay lies in [0, min(cap, base × 2^(attempt−1))]. **Validates: Requirements FR-JOB-006**

### Property 6: Single message per key

At most one email message exists per idempotency key, whatever the concurrency. **Validates: Requirements FR-JOB-002, FR-MAIL-004**

### Property 7: No delivery outside the rules

Outside production, no message to a non-allow-listed domain reaches any sender, and with provider `none` nothing is sent anywhere. **Validates: Requirements FR-MAIL-003, SEC-MAIL-005**

### Property 8: No personal data at rest beyond need

Every terminal email message has NULL recipient and params, and no log line, metric tag or stored error text contains an address, token or body. **Validates: Requirements SEC-MAIL-001, SEC-MAIL-002, SEC-MAIL-003**

### Property 9: Bounded concurrency

Running jobs never exceed the configured pool size, and queue growth does not grow worker memory. **Validates: Requirements FR-JOB-003, NFR-JOB-004**