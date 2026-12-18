# Requirements Document

Feature: email and background jobs infrastructure (Task 3)

Status: PROPOSED, awaiting founder approval (combined requirements and design approval, DEC-003). No implementation has started.
Design and trade-offs: [design.md](design.md). Roadmap position: Task 3, after Tasks 2a to 2c, before Task 4 (identity), which is the first consumer.

## Introduction

### Problem and actors

Verification, password reset and later notification emails must be sent reliably without making the user wait for the email provider and without ever sending one twice by accident or leaking private data. Other later work (reputation recompute, cleanup, optional AI analysis) needs the same machinery to run outside the request.

| Actor | Need |
|---|---|
| Feature code (identity, notifications, reputation) | Enqueue work atomically with its own database change; get at-least-once execution with retries |
| Operator (founder) | See what failed and why, requeue it, and know the queue is healthy, without reading personal data |
| End user | Receive each email once, quickly, and have the request that triggered it return fast |
| Attacker | Cause email floods, header injection, data exposure through logs, or real delivery from a non-production environment |

### Scope

In scope: a PostgreSQL-backed job queue with leases, bounded workers and retries; an email layer with a provider interface, a local sink, and safety controls; metrics, logs and cleanup.
Out of scope: concrete email templates and the flows that send them (Task 4 and later), an admin UI (Task 10), a real email provider account, any external delivery, and any queue technology other than PostgreSQL (no Kafka, RabbitMQ or Redis; see design section 3).

## Glossary

- **Job:** a unit of background work stored as a row in PostgreSQL.
- **Lease:** a time-limited claim a worker holds on a job; if it expires, another worker may take the job.
- **DEAD:** terminal job state after a permanent failure or exhausted attempts; needs an operator to requeue.
- **Idempotency key:** a caller-chosen string that makes repeating the same request create only one message.
- **Full jitter:** a retry delay chosen uniformly at random between zero and the exponential backoff limit.
- **SECURITY and NOTIFICATION:** the two email categories (DEC-011): security emails always send, notifications obey the feature flag.
- **Mailpit:** a local mail catcher that accepts SMTP and shows messages in a web page without delivering them anywhere.
## Requirements

Requirement IDs are kept (FR, NFR, SEC, OBS) so that the design and tests can refer to them.

### 3. Functional requirements

#### Jobs

**FR-JOB-001** WHEN feature code enqueues a job inside a database transaction, THE SYSTEM SHALL persist the job in that same transaction, so the job exists if and only if the surrounding change commits.
*Acceptance:* a test rolls back the caller's transaction and finds no job; a commit leaves exactly one job.

**FR-JOB-002** WHEN a job is enqueued with a deduplication key that already exists for the same job type, THE SYSTEM SHALL not create a second job and SHALL return the existing job's id.
*Acceptance:* concurrent enqueues of the same key from many threads leave exactly one row.

**FR-JOB-003** THE SYSTEM SHALL run jobs on a bounded pool of worker threads, with the maximum number of concurrent jobs, the claim batch size and the poll interval read from validated configuration.
*Acceptance:* startup fails on a pool size below 1 or above a documented ceiling; the number of jobs running at once never exceeds the configured size (tested with a latch).

**FR-JOB-004** WHEN a worker claims jobs, THE SYSTEM SHALL claim each job for exactly one worker at a time, using a lease with an expiry measured by the database clock.
*Acceptance:* with 8 workers and 2,000 jobs, no job runs concurrently with itself and every job finishes exactly once in the no-failure case.

**FR-JOB-005** IF a worker stops or crashes while holding a lease, THEN THE SYSTEM SHALL make the job claimable again after the lease expires, and SHALL count that claim as an attempt.
*Acceptance:* a test kills the worker mid-job (simulated) and the job completes after lease expiry; a job that crashes every attempt reaches the failed state instead of looping.

**FR-JOB-006** WHEN a job handler fails with a retryable error, THE SYSTEM SHALL schedule a retry using exponential backoff with full jitter, bounded by a configured base delay, maximum delay and maximum attempts.
*Acceptance:* tests verify the delay of attempt N lies within [0, min(cap, base × 2^N)] and that no retry is scheduled after the last attempt.

**FR-JOB-007** WHEN a job handler fails with a permanent error, or the attempts are exhausted, THE SYSTEM SHALL move the job to a terminal failed state (DEAD), keep a sanitized error summary, and SHALL NOT retry it again until an operator requeues it.

**FR-JOB-008** THE SYSTEM SHALL provide an operation to requeue a DEAD job (resetting its attempts and schedule), usable by code now and by an admin screen later.

**FR-JOB-009** WHEN the application shuts down, THE SYSTEM SHALL stop claiming new jobs, wait up to a configured time for running jobs, and release the leases of any job it did not finish.
*Acceptance:* a shutdown test shows no job left locked after the grace period.

**FR-JOB-010** THE SYSTEM SHALL support delayed jobs (run no earlier than a given time) and handler registration by job type, and SHALL refuse to start if a job type present in the queue has no registered handler only when configured to be strict; otherwise it SHALL leave such jobs untouched and report them in a metric.

**FR-JOB-011** THE SYSTEM SHALL delete finished jobs after a configured retention period and DEAD jobs after a longer configured period, in bounded batches, without locking the table for normal work.
*Acceptance:* a cleanup test with 100,000 old rows completes in bounded batches while claims continue.

#### Email

**FR-MAIL-001** WHEN feature code requests an email, THE SYSTEM SHALL record it and return immediately, and SHALL NOT call the email provider on the request thread.
*Acceptance:* with a provider that takes 2 seconds, the requesting call returns in under 50 ms at the 95th percentile (measured and reported).

**FR-MAIL-002** THE SYSTEM SHALL send email through a provider interface with these implementations: a recording fake for tests, a logging sink for development (metadata only), an SMTP sender that works with a local mail catcher and a later real provider, and a "none" setting that sends nothing.
*Acceptance:* the provider is selected by configuration only; the application code does not change between them.

**FR-MAIL-003** THE SYSTEM SHALL never deliver real email unless the environment is explicitly configured for it. Outside production, THE SYSTEM SHALL refuse to send to any recipient whose domain is not on a configured allow list and SHALL record the message as BLOCKED.
*Acceptance:* in LOCAL and STAGING, a message to a real-looking address is blocked and nothing reaches the SMTP server; the default allow list is test-only domains.

**FR-MAIL-004** THE SYSTEM SHALL prevent duplicate emails for the same logical message by an idempotency key, so enqueuing the same key twice creates one message.

**FR-MAIL-005** IF a send attempt may have reached the provider but its outcome is unknown (a crash or a timeout after submission), THEN THE SYSTEM SHALL retry with the same idempotency key and SHALL document that, for providers without idempotency support, a duplicate is possible in that narrow window. Verification and reset emails SHALL be designed so a duplicate is harmless.

**FR-MAIL-006** THE SYSTEM SHALL classify messages as SECURITY (verification, password reset, account security) or NOTIFICATION, and SHALL suppress NOTIFICATION messages while the email feature flag is off, while still sending SECURITY messages (DEC-011).

**FR-MAIL-007** THE SYSTEM SHALL validate recipient addresses and reject header injection (line breaks in addresses, subjects or header values) before recording a message.

**FR-MAIL-008** THE SYSTEM SHALL limit the number of messages recorded per recipient address per hour, with a configured limit, and SHALL record excess requests as THROTTLED without sending.

**FR-MAIL-009** WHEN the provider returns a permanent rejection (invalid mailbox, policy), THE SYSTEM SHALL mark the message FAILED without retrying; WHEN it returns a temporary failure or times out, THE SYSTEM SHALL retry per FR-JOB-006.

**FR-MAIL-010** THE SYSTEM SHALL pause sending for a configured time after a configured number of consecutive provider failures (a circuit breaker), so a provider outage does not exhaust retries of every queued message.

**FR-MAIL-011** THE SYSTEM SHALL provide a local mail catcher for development that shows sent messages without delivering them anywhere, started only on request.

## 4. Non-functional requirements

**NFR-JOB-001 Latency.** Enqueue adds at most one INSERT to the caller's transaction. Measured and reported, target under 10 ms at the 95th percentile on the local baseline machine.
**NFR-JOB-002 Throughput and fairness.** One worker pool of two threads processes at least 50 trivial jobs per second on the baseline machine (measured; a floor to detect accidental regressions, not a promise). A failing job never blocks other jobs.
**NFR-JOB-003 Database load.** The claim query uses an index and `EXPLAIN ANALYZE` on 100,000 rows shows no sequential scan of the job table. An idle queue costs at most one lightweight query per poll interval.
**NFR-JOB-004 Connections.** Workers hold a database connection only while claiming or completing a job, never while calling the email provider, and the worker count plus the web pool stays under the connection pool size.
**NFR-JOB-005 Recovery.** After an abrupt process kill, all pending and in-flight jobs resume without manual action, within one lease period.
**NFR-JOB-006 Retention.** Job and message tables stay bounded: finished rows are purged per FR-JOB-011.
**NFR-JOB-007 No new infrastructure.** The feature adds no service other than the optional local mail catcher container.

## 5. Security and privacy requirements

**SEC-MAIL-001** Personal data (recipient address, message variables, tokens) SHALL NOT appear in logs, metrics labels, error messages, URLs or exception text. Logs identify messages by id only.
**SEC-MAIL-002** Message variables that contain secrets (for example a verification token) SHALL be removed from the database as soon as the message reaches a terminal state, and SHALL NOT be stored beyond that. The identity module stores only a hash of the token.
**SEC-MAIL-003** Provider error text SHALL be redacted (email addresses, tokens) and truncated before storage.
**SEC-MAIL-004** SMTP credentials SHALL come from environment variables or a secret store and never from the repository, logs or fixtures. `.env.example` holds placeholders only.
**SEC-MAIL-005** Outside production the system SHALL fail closed: no provider configured means no sending.
**SEC-MAIL-006** Message HTML SHALL be built from escaped values; no user-controlled markup is interpolated unescaped.
**SEC-MAIL-007** Authorization: only server code can enqueue or requeue. No HTTP endpoint exposes the queue in this task.
**SEC-MAIL-008** Production SHALL refuse to start with the logging sink or an empty allow-list override, so a misconfiguration cannot silently drop or leak email.

## 6. Observability

**OBS-001** Metrics (Micrometer, no personal data in labels): jobs enqueued, started, succeeded, retried, dead, by type; queue depth by status; age of the oldest runnable job; claim and run durations; emails by outcome (sent, blocked, throttled, failed, suppressed); circuit breaker state.
**OBS-002** Structured log lines with job id, type, attempt and outcome at INFO for state changes and WARN for retries and DEAD.
**OBS-003** A failure signal: a warning log and a metric when a job reaches DEAD, and when the oldest runnable job is older than a configured threshold. (Alert routing is a later operations task.)

## 7. Failure states to cover

Handler throws; handler hangs (lease expires); database unavailable during claim or complete; two nodes claiming; clock skew between app and database; poison payload that cannot be deserialized; provider down for hours; provider returns success but the connection drops; recipient blocked or throttled; configuration invalid; queue full of failed jobs (backoff, not starvation); restart during a retry wait.

## 8. Dependencies and exclusions

Depends on: PostgreSQL 18 and Flyway (Task 2b), the feature flag for email notifications (Task 2a). Exclusions: templates for specific flows, bounce and complaint handling (later, needs a real provider), unsubscribe links for notifications (Task 16), real delivery, any paid service, an HTTP API for the queue.

## 9. Acceptance summary

Done when: every FR, NFR and SEC item above has a passing test or a recorded measurement; the tests run against real PostgreSQL through Testcontainers; the report lists passed, failed and unexecuted checks; no real email was sent; documentation, decision log, risk register and roadmap are updated.
