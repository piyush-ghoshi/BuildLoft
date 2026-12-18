# Design Document

Feature: email and background jobs infrastructure (Task 3). Decision: DEC-016, conditionally approved by the founder on 2026-12-18. Requirements: [requirements.md](requirements.md). Requirement IDs such as FR-JOB-001 refer to that file. Tasks: [tasks.md](tasks.md).

## Overview

Build a small job queue inside the existing PostgreSQL database and an email layer on top of it. Feature code enqueues work in its own database transaction. A bounded pool of worker threads in the same Spring Boot process claims jobs with `FOR UPDATE SKIP LOCKED`, runs them outside any transaction, and records the result. Email is one job type. A provider interface hides the sender: a recording fake in tests, a logging sink and a local mail catcher (Mailpit) in development, SMTP for a real provider later. The default provider is `none`, so nothing is ever sent unless someone configures it.

No Kafka, RabbitMQ, Redis or separate worker process. No real email is sent anywhere in this task. The production sender domain, provider and DNS records are deferred until the domain exists (DEC-016, DEC-017).

### Delivery semantics (stated plainly)

- **Jobs are processed at least once.** A job may run more than once (a crash after the work but before the result is recorded, or a lease that expires on a slow handler). Every handler must be idempotent. [FR-JOB-014]
- **Emails are sent at least once, with one narrow exception window.** Duplicate enqueues are impossible (unique idempotency key). A duplicate delivery is possible only when the process dies after the provider accepted a message and before `SENT` is recorded: then the retry sends again. This is inherent to any queue plus an external system without provider-side idempotency. [FR-EMAIL-005]
- Verification and reset messages are designed so a duplicate is harmless: the newest token replaces older ones (Task 4). Notifications tolerate a rare duplicate.

## Architecture

```
 request thread                         worker threads (bounded, same JVM)
 ┌───────────────────────────┐          ┌──────────────────────────────────────┐
 │ feature code              │          │ poller thread: wakes on interval or   │
 │  BEGIN                    │          │ when a worker finishes                │
 │   business change         │          │  1. claim up to free slots (1 stmt)   │
 │   EmailService.enqueue ───┼─ INSERT ─┤  2. connection released               │
 │     email_message + job   │  job     │  3. run handler (no transaction)      │
 │  COMMIT                   │          │  4. complete / retry / dead / defer   │
 └───────────────────────────┘          │     (one UPDATE guarded by lease token)│
                                        └──────────────┬───────────────────────┘
                                                       │ SendEmailHandler
                                                       ▼
        circuit breaker → RecipientPolicy → template → EmailSender (none | log | SMTP | recording)
        maintenance thread: reap abandoned leases, delete old rows in bounded batches, refresh metrics
```

Package by feature (tech baseline): `app.buildloft.jobs` (queue, worker, backoff, cleanup, metrics, health) and `app.buildloft.email` (messages, throttle, policy, senders, templates, handler). `email` depends on `jobs`. `jobs` knows nothing about email. Public APIs return small records, not persistence entities.

## Queue choice: custom implementation compared with db-scheduler

The founder asked for a brief comparison before implementing, and to proceed with the custom queue only if it stays justified. Facts below were read from the db-scheduler README (17.x), its Maven Central metadata and the POMs on 2026-12-18. Items marked "not verified" were not tested by me.

| Criterion | Custom (this design) | db-scheduler 17.3.0 |
|---|---|---|
| **Reliability** | New code. Mitigated by crash, concurrency and shutdown tests on real PostgreSQL (see Testing Strategy). | Mature and widely used in production according to its README. Clear advantage. |
| **Concurrency** | `FOR UPDATE SKIP LOCKED` claim in one statement, bounded pool. | PostgreSQL "lock-and-fetch" single statement, configurable threads and polling strategies. Equivalent. |
| **Crash recovery** | Lease expiry on the database clock, fencing token, attempt counted on claim, poison job goes DEAD. | Heartbeat updated every 5 min by default; an execution missing 6 heartbeats is declared dead and handled by a `DeadExecutionHandler` (about 30 minutes to recovery by default, configurable). Equivalent mechanism; our default recovery is faster (2 minutes). |
| **Transactional consistency** | Enqueue inside the caller's transaction, enforced. | Has a documented "transactionally staged job" example, so it can enqueue in the caller's transaction. Equivalent. Not verified by me against the Boot 4 starter. |
| **Retry management** | Exponential backoff with full jitter, floor, cap, max attempts, deferral without attempt. | Fixed and exponential backoff failure handlers and a max-retries handler. **No jitter built in** (the README has no mention); a custom handler would be needed. |
| **Terminal DEAD state, retention, requeue, status counts** (FR-JOB-007, 008, 011) | Built in: `DEAD` and `SUCCEEDED` rows are kept for 30 and 7 days, requeue is one UPDATE, queue depth by status is one query. | Completed executions are deleted. History and failure listing need a third-party extension (the README links to one) or our own table. Requeue of failed executions is also described as an extension. **We would write this layer ourselves anyway.** |
| **Payload and error control** (SEC-EMAIL-001 to 003) | Payload is an id only; error text redacted and cut before storage. | Task data defaults to Java serialization; JSON needs configuring. Error handling is a handler we would write. Solvable, but our redaction code is needed in both. |
| **Maintenance burden** | About 600 to 800 lines to own. | A dependency to track. The Boot 4 starter exists (`db-scheduler-spring-boot-4-starter`, from 17.0.0), so the combination has only a few releases of history. Core pulls both Jackson 2 and Jackson 3 and Gson in its POM (optionality not verified). Its own table and migrations to manage. |
| **Testing complexity** | We test everything ourselves. | We still need integration tests for our dead-letter, jitter, redaction and email-outbox layers, and crash tests of the integration. Less to test, not zero. |
| **Operational visibility** | Our metrics and health, tuned to our states. | Micrometer metrics and an actuator health indicator from the starter; a separate UI project exists. Good. |
| **Recurring tasks, multiple nodes** | Not built. Not needed in the pilot. | A core strength. |

**Conclusion.** Reliability and maturity favor db-scheduler. What decides it for the custom queue is that three mandatory requirements (a DEAD state kept 30 days with requeue, 7-day history of succeeded jobs, redacted errors and id-only payloads) are not provided by db-scheduler and would be a dead-letter layer we write and test anyway, plus a jitter handler. That layer is roughly half the custom code, so adopting db-scheduler would save the claim and lease logic (about 150 lines) at the price of a second schema, a young Boot 4 combination and two mental models. The custom queue stays justified, but not overwhelmingly: this is a judgment call and the margin is moderate.

**Material change?** No. The founder's condition is met and implementation proceeds.

**Decision rule for switching later.** Replace the claim and lease core with db-scheduler if any of these happens: recurring schedules (cron-like) become a requirement, the application runs on more than one node, sustained load exceeds what two workers handle (measured), or our crash and concurrency tests expose a defect we cannot fix cheaply. Handlers depend on the `JobQueue` and `JobHandler` interfaces only, so the switch is local to the `jobs` package.

### Why not the other options

| Option | Verdict |
|---|---|
| JobRunr 9.1.1 | Heavier, dashboard attack surface, some features in paid tiers (not verified). Rejected for the pilot. |
| Spring `@Async` and `@Scheduled` | Not durable and no atomic enqueue. Rejected. |
| Kafka, RabbitMQ, Redis, SQS | New infrastructure and failure modes for tens of messages a day; forbidden without an ADR (tech baseline). Rejected, no measured need. |
| Advisory locks for claiming | Held for a whole run and tied to a connection. Rejected. |
| `LISTEN/NOTIFY` wake-up | Not needed: an empty poll costs 0.06 ms (measured). Revisit only for sub-second delivery. |

## Data Models

One Flyway migration, `V2__jobs_and_email.sql`. Check constraints enforce state rules in the database.

```sql
CREATE TABLE job (
  id            bigserial PRIMARY KEY,
  type          text        NOT NULL CHECK (type ~ '^[a-z][a-z0-9._-]{0,62}$'),
  dedupe_key    text        CHECK (dedupe_key IS NULL OR length(dedupe_key) <= 200),
  payload       jsonb       NOT NULL DEFAULT '{}',
  status        text        NOT NULL DEFAULT 'PENDING'
                CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','DEAD')),
  run_at        timestamptz NOT NULL DEFAULT now(),
  attempts      int         NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  max_attempts  int         NOT NULL CHECK (max_attempts BETWEEN 1 AND 20),
  locked_until  timestamptz,
  lease_token   uuid,
  last_error    text        CHECK (last_error IS NULL OR length(last_error) <= 500),
  created_at    timestamptz NOT NULL DEFAULT now(),
  finished_at   timestamptz,
  CONSTRAINT job_running_has_lease CHECK (status <> 'RUNNING' OR (locked_until IS NOT NULL AND lease_token IS NOT NULL)),
  CONSTRAINT job_finished_has_time CHECK (status NOT IN ('SUCCEEDED','DEAD') OR finished_at IS NOT NULL)
);
CREATE UNIQUE INDEX job_dedupe ON job (type, dedupe_key) WHERE dedupe_key IS NOT NULL;
CREATE INDEX job_runnable ON job (run_at, id) WHERE status IN ('PENDING','RUNNING');
CREATE INDEX job_finished ON job (finished_at) WHERE status IN ('SUCCEEDED','DEAD');

CREATE TABLE email_message (
  id                  bigserial PRIMARY KEY,
  idempotency_key     text        NOT NULL UNIQUE CHECK (length(idempotency_key) <= 200),
  message_type        text        NOT NULL CHECK (message_type IN ('VERIFICATION','PASSWORD_RESET','NOTIFICATION','SYSTEM')),
  category            text        NOT NULL CHECK (category IN ('SECURITY','NOTIFICATION')),
  template            text        NOT NULL,
  recipient           text,                       -- NULL once the message is terminal
  params              jsonb,                      -- NULL once the message is terminal
  recipient_hash      bytea,                      -- HMAC-SHA256 for throttling; NULL after hash-retention
  requester_hash      bytea,                      -- HMAC of an optional requester key; NULL after hash-retention
  status              text        NOT NULL DEFAULT 'PENDING'
                      CHECK (status IN ('PENDING','SENT','FAILED','BLOCKED','THROTTLED','SUPPRESSED')),
  provider_message_id text,
  created_at          timestamptz NOT NULL DEFAULT now(),
  finished_at         timestamptz,
  CONSTRAINT email_terminal_scrubbed CHECK (status = 'PENDING' OR (recipient IS NULL AND params IS NULL AND finished_at IS NOT NULL))
);
CREATE INDEX email_throttle_recipient ON email_message (recipient_hash, message_type, created_at) WHERE recipient_hash IS NOT NULL;
CREATE INDEX email_throttle_requester ON email_message (requester_hash, message_type, created_at) WHERE requester_hash IS NOT NULL;
CREATE INDEX email_throttle_global    ON email_message (message_type, created_at);
CREATE INDEX email_finished           ON email_message (finished_at) WHERE finished_at IS NOT NULL;
```

The `email_terminal_scrubbed` constraint makes SEC-EMAIL-002 a database rule: a row cannot become terminal while it still holds an address or parameters, so no code path can forget to scrub.

**Measured index justification** (PostgreSQL 18, 100,000 finished rows and 250 pending rows, scratch database):

| Claim query (`ORDER BY run_at, id LIMIT 10 FOR UPDATE SKIP LOCKED`) | Plan | Execution | Buffers |
|---|---|---|---|
| Without a dedicated index | sequential scan, 100,200 rows filtered out | 12.8 ms | 1,044 |
| With `job_runnable` | index scan | 0.24 ms | 12 |
| Empty poll, with the index | index scan | 0.06 ms | 5 |

A cleanup delete written as `id IN (subquery)` chose a hash join with a full scan (28.6 ms for 5,000 rows on 100,000), so cleanup selects ids through the index into an array and deletes by primary key. All these measurements come from one laptop. They are re-run with the real schema in the Task 3 report (NFR-PERF-003).

## Components and Interfaces

### Job queue

```java
interface JobQueue {                       // used by feature code and the worker
  long enqueue(NewJob job);                // MANDATORY transaction; returns the id (existing id on dedupe)
  boolean requeue(long jobId);             // DEAD -> PENDING, attempts reset
}
record NewJob(String type, String dedupeKey, String payloadJson, Instant runAt, Integer maxAttempts) {}
interface JobHandler { String type(); void handle(JobContext ctx) throws Exception; }
record JobContext(long jobId, String type, int attempt, String payloadJson) {}
class RetryableJobException extends RuntimeException {}      // temporary: retry with backoff
class PermanentJobException extends RuntimeException {}      // go DEAD now
class JobDeferredException extends RuntimeException { Duration delay; }  // not tried: attempt is given back
```

Implementation `JdbcJobQueue` uses Spring `JdbcClient`; there is no JPA in the project yet and the SQL is the design.

### Claim, run, record

One statement claims; `attempts` increases on claim so a job that crashes the JVM every time still reaches the cap.

```sql
WITH picked AS (
  SELECT id FROM job
   WHERE status IN ('PENDING','RUNNING') AND run_at <= now()
     AND (locked_until IS NULL OR locked_until < now())
     AND type = ANY(:handledTypes)
   ORDER BY run_at, id
   LIMIT :freeSlots
   FOR UPDATE SKIP LOCKED)
UPDATE job j SET status = 'RUNNING', attempts = attempts + 1,
       locked_until = now() + make_interval(secs => :leaseSeconds), lease_token = gen_random_uuid()
  FROM picked WHERE j.id = picked.id
RETURNING j.id, j.type, j.payload::text, j.attempts, j.max_attempts, j.lease_token;
```

- The **reaper** (every `reap-interval`, default 15 s) runs first: a `RUNNING` job whose lease expired and whose attempts are already at the maximum becomes `DEAD` with `last_error = 'lease expired after the last attempt'`, so a poison job cannot run again. [FR-JOB-005]
- The handler runs on a worker thread with no transaction and no connection held. [NFR-REL-001]
- Completion is a single UPDATE guarded by the token. Zero rows updated means the lease was lost: the result is discarded and logged. [FR-JOB-013]

```sql
UPDATE job SET status='SUCCEEDED', finished_at=now(), locked_until=NULL, lease_token=NULL, payload='{}'
 WHERE id=:id AND lease_token=:token;
```

- **Retry** sets `status='PENDING'`, `run_at = now() + :delay`, clears the lease, stores the redacted error. **DEAD** sets terminal state and keeps the redacted error.
- **Deferral** sets `PENDING`, `run_at = now() + :delay` and `attempts = attempts - 1`.
- **Watchdog:** a hung handler would hold its worker slot forever and run concurrently with its own re-claim. Each running job schedules an interrupt at `lease - 10 s`. Handlers must respect interruption (SMTP timeouts bound the email handler anyway).

### Worker and lifecycle

A dedicated poller thread waits for `poll-interval` or a wake-up signal, claims `min(freeSlots, claim-batch-size)` jobs and submits each to a fixed pool. When a job finishes it wakes the poller so a busy queue drains without waiting for the interval (this is what makes 50 jobs per second possible with two workers). An idle queue costs one claim query per interval. [FR-JOB-003, NFR-PERF-002]

`SmartLifecycle`: start after the context is ready, stop early. On stop: stop claiming, wait up to `shutdown-grace`, interrupt what remains, then return the leases of unfinished jobs in one statement (`status='PENDING', run_at=now(), lease cleared, attempts = attempts - 1`, guarded by token). Shutdown is not the job's fault, so it does not cost an attempt. [FR-JOB-009]

Connection budget: Hikari's default is 10 connections. A worker holds one for milliseconds, twice per job. A configuration test asserts `worker-threads + 2 <= pool size`. [NFR-REL-001]

### Backoff

`delay = uniform(floor', bound)` with `bound = min(max-delay, base × 2^(attempt−1))` and `floor' = min(min-delay, bound)`. Defaults for email: base 30 s, maximum 1 h, floor 1 s, 8 attempts. Full jitter prevents synchronized retries after a provider outage; the floor avoids a near-zero delay that would hammer a failing provider. The random source is injectable so tests are deterministic. [FR-JOB-006]

### Email: enqueue path

`EmailService.enqueue(EmailRequest)` requires a transaction (`Propagation.MANDATORY`) and returns an `EnqueueResult(status, messageId)` without ever throwing for throttling, so the caller can answer the same way whether or not the account exists. [FR-EMAIL-016]

1. Validate the address (strict ASCII pattern, one address, at most 254 characters, no quotes, comments, line breaks or NUL) and reject any CR, LF or NUL in parameter values. [FR-EMAIL-007]
2. Normalize the address (lowercase domain; the local part is kept as given). Compute `recipient_hash = HMAC-SHA256(secret, type + ":" + normalized address)` and, when the caller supplies a requester key, `requester_hash`.
3. Take transaction-scoped advisory locks on the recipient hash and, when a requester key is supplied, on the requester hash, always in ascending key order so two requests that share both can never wait on each other in a circle. These make the recipient and requester limits exact under concurrency. The global limit is not locked: a lock there would make every enqueue of a class wait for the one before it until its transaction commits. The global cap is therefore soft by at most (enqueue transactions open at once - 1), bounded by the connection pool (default 10). Measured in `EmailConcurrencyMeasurementTest`. [FR-EMAIL-008, 014, 015]
4. Normal path: look the idempotency key up once. If it exists, return `DUPLICATE` with the existing id and count nothing. [FR-EMAIL-004]
5. If the message is a NOTIFICATION and the flag is off: terminal row `SUPPRESSED`. [FR-EMAIL-006]
6. Check limits against accepted rows from the last hour: per recipient and class, per requester and class, and a global cap per class (three logical limits, currently three indexed COUNT queries). Over any limit: terminal row `THROTTLED`, no job. Only accepted rows (PENDING, SENT, FAILED, BLOCKED) count, so throttled attempts do not extend a lock-out, and each class has its own counters, so a flood of verification emails cannot use up someone's password-reset allowance. [FR-EMAIL-008, 014, 015, 017]
7. Insert the message with `ON CONFLICT (idempotency_key) DO NOTHING`, then insert the `job` (`type='email.send'`, `dedupe_key=idempotency key`, payload `{"messageId":N}` only).
8. Exceptional path: the same key can reach two transactions that hold different locks (a different address or requester), so the lookup in step 4 can miss a row another open transaction is about to commit. The INSERT in step 7 then waits for that transaction. If it commits, the INSERT does nothing and the key is looked up a second time; the caller gets `DUPLICATE` with the winner's id. If it rolls back, the INSERT proceeds. Forced deterministically in `EmailIdempotencyConflictTest`. [FR-EMAIL-004]
Terminal rows written in steps 5 and 6 never hold an address or parameters (the check constraint forbids it).

**Throttle defaults** (all configurable). The founder fixed one number: five emails per address per hour. The others are provisional starting points that need real data.

| Message class | Per address per hour | Per requester per hour | Global per hour |
|---|---|---|---|
| VERIFICATION | 5 | 20 | 500 |
| PASSWORD_RESET | 5 | 10 | 300 |
| NOTIFICATION | 5 | 20 | 200 |
| SYSTEM | 5 | 10 | 50 |

**Abuse analysis.**
- *Repeated resend clicks:* the sixth request in an hour is throttled; the previous emails remain valid in the inbox (Task 4 sets token lifetime and replacement rules).
- *Exhausting a victim's recovery allowance:* counters are per class, so verification spam does not touch recovery. An attacker who requests resets for a victim can still use up that victim's five reset emails for the hour. The victim already holds those emails, and Task 4 must make the newest valid link work and rate limit by requester (the `requester key`). We do not claim to solve this fully here.
- *Account enumeration:* `EnqueueResult` never throws and the enqueue cost does not depend on the throttle outcome (every path inserts one row). Callers (Task 4) must return the same response and similar timing whatever the outcome. [FR-EMAIL-016]
- *Distributed abuse (many addresses):* the requester limit and the global cap bound provider use. The global cap for security classes is a safety valve, deliberately high; if an attacker triggers it, new verification emails stop for everyone until the hour passes, which is why it is only a last resort and why Task 4 must add per-IP and per-account limits at the endpoint. The notification cap never blocks security messages. [FR-EMAIL-015]

### Email: send path

`SendEmailHandler` loads the message by id (short read) and then, with no transaction open:

1. If the message is already terminal, return success (idempotent re-run).
2. **Circuit breaker:** if open, throw `JobDeferredException` with the remaining pause. The provider is not contacted and no attempt is used. [FR-EMAIL-010]
3. **Recipient policy:** in production every valid address is allowed. Elsewhere only allow-listed domains; otherwise finish the message as `BLOCKED` and succeed without sending. [FR-EMAIL-003]
4. Render the template (escaped values only), then call `EmailSender.send` with connect, read and write timeouts. [FR-EMAIL-012, SEC-EMAIL-006]
5. Record the result in a short transaction: `SENT` with the provider id, or `FAILED` for a permanent rejection (SMTP 5xx), scrubbing recipient and params in the same UPDATE. A temporary failure (SMTP 4xx, timeout, connection error) throws `RetryableJobException`. [FR-EMAIL-009, SEC-EMAIL-002]

When attempts run out the job goes DEAD and a hook finishes the message as `FAILED`, scrubbing it, so personal data never outlives a dead job. [SEC-EMAIL-002]

### Provider interface

```java
interface EmailSender { SendResult send(OutgoingEmail email) throws EmailSendException; }  // Permanent | Temporary
```

| Implementation | Used in | Behavior |
|---|---|---|
| none (default) | everywhere unless configured | sends nothing; messages end as SUPPRESSED at send time |
| `RecordingEmailSender` | tests | keeps messages in memory; can be told to fail or delay |
| `LoggingEmailSender` | development | logs message id and template name only, never address, body or token; refused in production |
| `SmtpEmailSender` | Mailpit now, a real provider later | Jakarta Mail (`spring-boot-starter-mail`); STARTTLS required unless the host is loopback; credentials from the environment; mandatory timeouts |

The first real provider will be chosen after the domain exists. SMTP keeps the choice open (most providers offer SMTP). No provider is evaluated or registered in this task.

**Not implemented:** a deterministic `Message-ID` header. Jakarta Mail rewrites it on send, and no provider deduplication is assumed. The message id travels in an `X-BuildLoft-Message-Id` header instead, which contains no personal data.

### Circuit breaker

In memory, per process: after `failure-threshold` consecutive temporary failures (default 5) the breaker opens for `open-duration` (default 5 minutes). While open, handlers defer without calling the provider. After the pause one probe is allowed; success closes it. Exposed as a gauge. [FR-EMAIL-010]

### Local mail testing

`docker-compose.yml` gains a `mailpit` service under the compose profile `mail`: image `axllent/mailpit:v1.35.1` (tag read from Docker Hub today), SMTP on `127.0.0.1:1025` and the web page on `127.0.0.1:8025`, both loopback-only, with no outbound relay. It starts only with `docker compose --profile mail up -d mailpit`. A Spring profile `mailpit` points the application at it. Production safety: the application refuses to start in production with an SMTP host of `localhost`, `127.0.0.1`, `::1` or `mailpit` [FR-EMAIL-013], and any production Compose file will not contain the service (no production Compose file exists yet; this is checked again when one is created).

Integration tests start the same image with Testcontainers and read received messages through Mailpit's HTTP API. GreenMail 2.1.18 was considered and not used: its Jakarta Mail and Boot 4 compatibility was not verified and it adds a dependency. [FR-EMAIL-011]

### Templates and links

Templates are Java classes registered by id; each renders subject, text and HTML from a typed parameter map, escaping every value with one helper. No template engine is added. Task 3 ships one template, `system.test`. Verification and reset templates are Task 4. `EmailLinks` builds absolute links from `buildloft.email.link-base-url` (default: `buildloft.public-base-url`), percent-encodes path segments and query values, and rejects `..`, backslashes and control characters. [FR-CONF-002, SEC-EMAIL-006]

## Configuration

`buildloft.jobs.*` and `buildloft.email.*` are validated at startup in the same way as the existing properties; an invalid value stops the application with the property name. Domain-dependent values have no baked-in default outside the local profile (DEC-017, [domain-configuration.md](../../../docs/engineering/domain-configuration.md)).

| Key | Default | Rule |
|---|---|---|
| `jobs.enabled` | true | false disables the poller |
| `jobs.worker-threads` | 2 | 1 to 8, and at most pool size minus 2 |
| `jobs.claim-batch-size` | worker-threads | 1 to 50 |
| `jobs.poll-interval` | 2 s | 100 ms to 60 s |
| `jobs.reap-interval` | 15 s | 1 s to 5 min |
| `jobs.lease` | 120 s | at least the email send timeouts plus 30 s |
| `jobs.shutdown-grace` | 25 s | 0 to 120 s |
| `jobs.strict-handlers` | false | when true, startup fails if the queue holds unhandled types |
| `jobs.retry.base-delay` / `max-delay` / `min-delay` / `max-attempts` | 30 s / 1 h / 1 s / 8 | max-attempts 1 to 20 |
| `jobs.retention.succeeded` / `dead` | 7 d / 30 d | at least 1 day |
| `jobs.retention.batch-size` / `cleanup-interval` | 5,000 / 10 min | 100 to 50,000 / 1 min to 1 day |
| `jobs.alert.oldest-runnable-age` | 10 min | warn threshold |
| `email.provider` | none | `none`, `log`, `smtp`; `recording` only in tests |
| `email.from-address`, `email.from-name` | none | required when the provider is not `none`; valid address |
| `email.link-base-url` | `public-base-url` | http or https; https in production |
| `email.smtp.host`, `port`, `username`, `password`, `starttls` | none, 587, none, none, true | host and port required for `smtp`; password only from the environment |
| `email.smtp.connect-timeout` / `read-timeout` / `write-timeout` | 5 s / 10 s / 10 s | mandatory, bounded |
| `email.allowed-recipient-domains` | `*.test`, `example.com`, `example.org`, `example.net`, `localhost` | enforced outside production only |
| `email.throttle.<class>.recipient-per-hour` / `requester-per-hour` / `global-per-hour` | table above | 1 to 100,000 |
| `email.hash-secret` | none | at least 32 bytes; required in production; outside production an ephemeral random secret is generated at start with a warning |
| `email.retention.finished` / `hash-retention` | 14 d / 24 h | finished metadata at least 1 day; hashes at least 2 hours |
| `email.breaker.failure-threshold` / `open-duration` | 5 / 5 min | |

Production refuses to start (SEC-EMAIL-008, FR-EMAIL-013) with: provider `log` or `recording`; no hash secret of 32 bytes; SMTP without STARTTLS; an SMTP host that is loopback or the Mailpit name; `public-base-url` or `link-base-url` that is not https or points at a loopback or private host. `.env.example` gains placeholders only.

## Sensitive data handling

| Data | Where it exists | Protection |
|---|---|---|
| Recipient address | `email_message.recipient` while PENDING | Set NULL when the message is terminal; a database constraint forbids otherwise. Never logged. Metrics have no address labels. Logs show the message id. |
| Template parameters (links, tokens) | `email_message.params` while PENDING | Same. Task 4 stores only a hash of the token, so no usable token stays in the database after sending. |
| Throttle history | `recipient_hash`, `requester_hash` | HMAC with a secret kept outside the database. Set NULL after `hash-retention` (24 h), well before the 14-day metadata purge. |
| Provider error text | `job.last_error` | Redacted (addresses, URLs, long tokens) and cut to 500 characters. |
| SMTP password, hash secret | environment | Never in Git, logs, fixtures or `.env.example` values. |
| Job payload | `job.payload` | Ids only. A test asserts the email job payload holds only `messageId`. Cleared on success. |

Account deletion (Task 16) must remove any remaining message rows for a user; the schema stores no user id yet, and the identity task adds the link it needs. Retention purge removes terminal rows after 14 days regardless.

## Observability

Micrometer meters, no personal data in tags: `buildloft.jobs.enqueued{type}`, `.started`, `.succeeded`, `.retried`, `.dead`, `.unhandled{type}`; timers `buildloft.jobs.claim.duration` and `buildloft.jobs.run.duration{type}`; gauges `buildloft.jobs.queue.depth{status}` and `buildloft.jobs.oldest.runnable.age.seconds`; `buildloft.email.outcome{outcome}`; `buildloft.email.breaker.open`. Gauges are refreshed by the maintenance thread, not on every scrape. Log lines are structured with job id, type, attempt and outcome, at WARN on retry and ERROR on DEAD. The actuator still exposes only `health`; metrics stay internal until the operations task decides on export. The health indicator reports DOWN only when the poller thread has died. A backlog is a metric and a warning, not a health failure, so a provider outage does not take the site out of rotation. [OBS-001 to OBS-003]

## Error Handling

| Failure | Behavior |
|---|---|
| Handler throws | Retry with backoff up to the cap, then DEAD with a redacted error |
| Handler hangs | Watchdog interrupts it before the lease ends; if it still hangs, the lease expires and another claim retries; the old worker's late result is rejected by the token |
| JVM killed mid-job | Lease expires, job retries, the claim already counted an attempt |
| Database down during claim | Poller logs at WARN and waits one interval; no tight loop |
| Database down during completion | Job stays RUNNING and is retried after the lease; handlers are idempotent |
| Two nodes | `SKIP LOCKED` and fencing tokens keep claims disjoint |
| Clock skew | All timing uses the database clock |
| Poison payload | Permanent error, DEAD at once |
| Provider down for hours | Circuit breaker pauses sending; jobs wait without using attempts; resumes by itself |
| Provider accepts then the connection drops | Retry may duplicate (documented) |
| Queue full of failing jobs | Backoff moves them aside; other jobs keep flowing; the partial index keeps claims fast |
| Restart during a retry wait | `run_at` is stored; nothing is lost |
| Misconfiguration | Startup fails and names the properties |
| Requests aimed at one victim | Per-class, per-address limit; accepted-only counting |

## Testing Strategy

All persistence, concurrency, crash and shutdown tests run against real PostgreSQL through Testcontainers. No mocks for the queue. Test names map to requirement IDs in the traceability table of [requirements.md](requirements.md).

| Area | Tests |
|---|---|
| Enqueue and dedupe | Rollback leaves no job; commit leaves one; 32 threads with one key leave one row; enqueue without a transaction fails; a future run time is respected. |
| Claim and concurrency | 8 workers and 2,000 jobs: each finishes exactly once and never runs concurrently with itself; running jobs never exceed the pool size; only handled types are claimed; strict mode fails startup. |
| Recovery | Simulated crash after claim: job completes after the lease; an always-crashing handler ends DEAD at the cap; a stale completion is rejected. |
| Retry | Backoff bounds with a deterministic random source; none after the last attempt; permanent error goes DEAD; requeue resets; deferral costs no attempt. |
| Shutdown | A running job is interrupted after the grace period and its lease returned without an attempt. |
| Cleanup | 100,000 old rows purged in bounded batches while claims continue; plans use the indexes. |
| Email enqueue | Duplicate key creates one message; flag off suppresses notifications and sends security messages; classes keep separate counters; the sixth message in an hour is throttled; throttled attempts do not extend the window; requester and global caps; header injection attempts rejected; the enqueue latency is measured. |
| Send path | Blocked domain outside production reaches no sender; none sends nothing; permanent failure scrubs; temporary failure retries; breaker opens, defers and recovers; the documented duplicate case. |
| Privacy | Capture all log output during a full send and assert it contains no address, token or body; recipient and params are NULL after every terminal state; redaction unit tests. |
| Startup | Production with `log`, without a secret, without TLS, with a loopback SMTP host or an http base URL fails. |
| End to end | The application sends `system.test` through SMTP to a Mailpit Testcontainer and the test reads it back through Mailpit's API. |
| Measurements | Enqueue p95, jobs per second with two workers, `EXPLAIN ANALYZE` for claim, cleanup and throttle counts at 100,000 rows, connection usage under load. |

Tests that need Mailpit use Testcontainers, so they run in CI. No test contacts an external service.

## Correctness Properties

Invariants the tests must hold under any interleaving of workers, crashes and retries.

### Property 1: Atomic enqueue

A job exists if and only if the transaction that enqueued it committed. **Validates: Requirements 1.1**

### Property 2: At most one live lease

At any instant a job has at most one worker holding a valid lease, and a worker whose lease expired cannot change the job's state. **Validates: Requirements 2.2, 3.5**

### Property 3: No lost job

Every committed job eventually reaches SUCCEEDED or DEAD, or is still PENDING or RUNNING with a future lease or run time; no state transition drops a job. **Validates: Requirements 3.1, 3.3, 15.5**

### Property 4: Bounded attempts

The number of handler invocations per job never exceeds `max-attempts`, including attempts cut short by a crash; a deliberate deferral or shutdown does not add an attempt. **Validates: Requirements 3.1, 3.2, 3.6, 11.2**

### Property 5: Bounded delay

Every retry delay lies between min(min-delay, bound) and bound, where bound is min(max-delay, base × 2^(attempt−1)). **Validates: Requirements 3.2**

### Property 6: Single message per key

At most one email message and one email job exist per idempotency key, whatever the concurrency. **Validates: Requirements 1.2, 8.1**

### Property 7: No delivery outside the rules

Outside production, no message to a non-allow-listed domain reaches any sender, and with provider `none` nothing is sent anywhere. **Validates: Requirements 7.1, 7.2**

### Property 8: No personal data at rest beyond need

Every terminal email message has NULL recipient and params (enforced by a database constraint), and no log line, metric tag or stored error text contains an address, token or body. **Validates: Requirements 12.1, 12.2, 12.3**

### Property 9: Bounded concurrency

Running jobs never exceed the configured pool size, and queue growth does not grow worker memory. **Validates: Requirements 2.1, 15.4**

### Property 10: Throttling is class-isolated and accepted-only

A message counts toward a limit only if it was accepted, and one class's traffic never reduces another class's allowance. **Validates: Requirements 10.1, 10.5**

## Decisions recorded and what remains open

Approved by the founder on 2026-12-18 and not reopened: PostgreSQL queue; retention of 7, 30 and 14 days (configurable); five emails per address per hour to start; separate policies per class; Mailpit on loopback, started on request, never in production; production delivery deferred.

Resolved by me as routine details: throttle defaults other than five per address (table above, provisional); hash retention 24 hours; SMTP via Jakarta Mail first; no deterministic `Message-ID`.

Open and not needed in this task: sending domain, email provider, SPF, DKIM and DMARC (after the domain is bought); bounce and complaint handling and unsubscribe links (need a real provider and Task 16).

## Risks

| Risk | Mitigation |
|---|---|
| Duplicate email in the crash window (RISK-020) | Documented; harmless for verification and reset; unique idempotency key |
| Personal data left in tables or logs (RISK-021) | Database constraint, scrub on terminal state, hash expiry, retention purge, log-capture test |
| Accidental real email from a non-production environment (RISK-022) | Provider default `none`, allow list, production-only strictness, no credentials in the repository |
| Own queue has a bug (RISK-023) | Real-PostgreSQL concurrency, crash and shutdown tests; switch rule above; handlers depend on interfaces only |
| Sending domain not ready (RISK-024) | Local and Mailpit testing only |
| Email flood used against a victim | Per-class, per-address limits now; per-IP and per-account limits at the endpoint in Task 4 |
| Global security cap used to block everyone's verification | Cap is high and a last resort; requester limits and endpoint limits come first |
