# Requirements Document

Feature: email and background jobs infrastructure (Task 3). Decision: DEC-016 (conditionally approved by the founder on 2026-12-18). Design: [design.md](design.md). Tasks: [tasks.md](tasks.md).

## Introduction

Verification, password reset and later notification emails must be sent reliably without making the user wait for the email provider, without ever sending one twice by accident, and without leaking private data. Other later work (reputation recompute, cleanup, optional AI analysis) needs the same machinery to run outside the request.

This task builds a PostgreSQL-backed job queue and an email layer on top of it. It builds no sign-up, rating, moderation, business or identity feature, sends no real email, and buys or configures nothing.

**Numbering.** Every acceptance criterion has a number for the spec validator (for example 3.2) and a stable descriptive ID in square brackets (for example [FR-JOB-006]). Design and tests refer to the ID; the traceability table at the end maps IDs to criteria and to the tests that prove them. Do not remove IDs.

### Actors

| Actor | Need |
|---|---|
| Feature code (identity, notifications, reputation) | Enqueue work atomically with its own database change and get at-least-once execution with retries |
| Operator (founder) | See what failed and why, requeue it, and know the queue is healthy, without reading personal data |
| End user | Receive each email once, quickly, and have the triggering request return fast |
| Attacker | Cause email floods, exhaust someone's recovery allowance, probe for existing accounts, inject headers, read data from logs, or trigger real delivery from a non-production environment |

### Scope

In scope: PostgreSQL job queue with leases, bounded workers and retries; email layer with a provider interface, a local sink, safety controls, throttling and retention; metrics, logs and cleanup; local mail testing with Mailpit.
Out of scope: concrete verification or reset templates and flows (Task 4), an admin screen (Task 10), a real email provider or sending domain, DNS records, any external delivery, any queue technology other than PostgreSQL (no Kafka, RabbitMQ or Redis), and any HTTP endpoint for the queue.

## Glossary

- **Job:** a unit of background work stored as a row in PostgreSQL.
- **Lease:** a time-limited claim a worker holds on a job. If it expires, another worker may take the job.
- **Fencing token:** a random value stored with the lease. Only the holder of the current token may complete the job, so a stale worker cannot overwrite a newer result.
- **DEAD:** terminal job state after a permanent failure or exhausted attempts. An operator must requeue it.
- **Deferral:** rescheduling a job without counting an attempt, used when we deliberately did not try (circuit breaker open, shutdown).
- **Idempotency key:** a caller-chosen string that makes repeating the same request create only one message.
- **Full jitter:** a retry delay chosen uniformly at random between a floor and the exponential limit.
- **Message class:** VERIFICATION, PASSWORD_RESET, NOTIFICATION or SYSTEM. Each class has its own throttle counters.
- **Category:** SECURITY (verification, password reset, system) or NOTIFICATION. Notifications obey the email feature flag (DEC-011), security emails always send.
- **Mailpit:** a local mail catcher that accepts SMTP and shows messages in a web page without delivering anything.

## Requirements

### Requirement 1: Transactional job creation

**User Story:** As feature code, I want to enqueue work in the same transaction as my own change, so that the work exists if and only if my change was committed.

#### Acceptance Criteria

1.1 [FR-JOB-001] WHEN feature code enqueues a job inside a database transaction, THE Job Queue SHALL persist the job in that same transaction, and SHALL reject an enqueue made without an active transaction.
1.2 [FR-JOB-002] WHEN a job is enqueued with a deduplication key that already exists for the same job type, THE Job Queue SHALL not create a second job and SHALL return the existing job's id.
1.3 [FR-JOB-012] WHEN a job is enqueued with a future run time, THE Job Queue SHALL not run it before that time, measured on the database clock.

### Requirement 2: Atomic claiming and bounded execution

**User Story:** As an operator, I want a fixed number of workers that never run the same job twice at once, so that load and behavior stay predictable.

#### Acceptance Criteria

2.1 [FR-JOB-003] THE Job Worker SHALL run jobs on a bounded pool whose size, claim batch size and poll interval come from validated configuration, and SHALL fail startup on an invalid value.
2.2 [FR-JOB-004] WHEN a worker claims jobs, THE Job Queue SHALL give each job to exactly one worker at a time, using a lease with an expiry measured by the database clock.
2.3 [FR-JOB-010] THE Job Worker SHALL claim only job types that have a registered handler, SHALL leave other jobs untouched, SHALL count them in a metric, and SHALL refuse to start when configured as strict and such jobs exist.

### Requirement 3: Failure handling and recovery

**User Story:** As an operator, I want failed and abandoned jobs to be retried a bounded number of times and then parked for inspection, so that nothing is lost and nothing loops forever.

#### Acceptance Criteria

3.1 [FR-JOB-005] IF a worker stops or crashes while holding a lease, THEN THE Job Queue SHALL make the job claimable again after the lease expires, SHALL count the claim as an attempt, and SHALL move a job that already used all attempts to DEAD instead of running it again.
3.2 [FR-JOB-006] WHEN a handler fails with a retryable error, THE Job Worker SHALL schedule a retry using exponential backoff with full jitter, bounded by a configured floor, base delay, maximum delay and maximum attempts.
3.3 [FR-JOB-007] WHEN a handler fails with a permanent error, or the attempts are exhausted, THE Job Worker SHALL move the job to DEAD, keep a redacted error summary, and not retry it until an operator requeues it. A failure that is neither classified as permanent nor as retryable SHALL be treated as retryable.
3.4 [FR-JOB-008] THE Job Queue SHALL provide an operation that requeues a DEAD job with attempts reset and a new run time.
3.5 [FR-JOB-013] WHEN a worker finishes after its lease expired or was taken over, THE Job Queue SHALL reject the stale result and leave the job's state to the current lease holder.
3.6 [FR-JOB-009] WHEN the application shuts down, THE Job Worker SHALL stop claiming, wait up to a configured grace period for running jobs, interrupt the rest, and return their leases without counting an attempt.
3.7 [FR-JOB-014] THE documentation SHALL state that processing is at-least-once, and every handler SHALL be written to be idempotent.

### Requirement 4: Retention and cleanup

**User Story:** As an operator, I want finished jobs and email metadata removed on schedule, so that the tables stay small and personal data is not kept longer than needed.

#### Acceptance Criteria

4.1 [FR-JOB-011] THE Job Queue SHALL delete succeeded jobs after 7 days, DEAD jobs after 30 days and finished email metadata after 14 days, with all three configurable, in bounded batches that do not block claiming.

### Requirement 5: Email never blocks the request

**User Story:** As an end user, I want my request to return quickly even when the email provider is slow or down.

#### Acceptance Criteria

5.1 [FR-EMAIL-001] WHEN feature code requests an email, THE Email Service SHALL record it and return without contacting the provider.
5.2 [FR-EMAIL-012] THE Email Sender SHALL be called only from a job handler that holds no database transaction and no database connection while it waits for the provider.

### Requirement 6: Provider abstraction and local testing

**User Story:** As a developer, I want to test email locally without delivering anything, and to change provider by configuration only.

#### Acceptance Criteria

6.1 [FR-EMAIL-002] THE Email Service SHALL send through a provider interface with these implementations, chosen by configuration only: none (default, sends nothing), recording (tests), logging (development, metadata only), SMTP.
6.2 [FR-EMAIL-011] THE repository SHALL provide a Mailpit container under a Docker Compose profile, bound to loopback only and started only on request, and the integration test SHALL send through SMTP to it and read the message back.
6.3 [FR-EMAIL-013] THE application SHALL refuse to start in production when the SMTP host is a loopback address or the Mailpit host name, and THE production deployment files SHALL not include Mailpit.

### Requirement 7: No accidental delivery

**User Story:** As the founder, I want certainty that development and staging never email real people.

#### Acceptance Criteria

7.1 [FR-EMAIL-003] OUTSIDE production, THE Email Service SHALL record a message to any recipient whose domain is not on the configured allow list as BLOCKED, and SHALL deliver nothing.
7.2 [SEC-EMAIL-005] IF no provider is configured, THEN THE Email Service SHALL send nothing.
7.3 [SEC-EMAIL-008] IN production THE application SHALL refuse to start with the logging or recording provider, without a hash secret of at least 32 bytes, without TLS for SMTP, or with a non-https public or link base URL.

### Requirement 8: Idempotency and duplicate prevention

**User Story:** As an end user, I want one email per request, even when the system retries.

#### Acceptance Criteria

8.1 [FR-EMAIL-004] WHEN the same idempotency key is enqueued more than once, THE Email Service SHALL create one message and one job.
8.2 [FR-EMAIL-005] THE documentation SHALL state that a duplicate is possible when a crash happens after the provider accepted a message and before SENT is recorded, and templates for verification and reset SHALL be designed so a duplicate is harmless.

### Requirement 9: Message classes and input safety

**User Story:** As an end user, I want security emails always delivered and notifications to respect my setting, and I want attackers unable to inject headers.

#### Acceptance Criteria

9.1 [FR-EMAIL-006] WHILE the email notification flag is off, THE Email Service SHALL suppress NOTIFICATION messages and SHALL still send SECURITY messages.
9.2 [FR-EMAIL-007] THE Email Service SHALL validate the recipient address and reject line breaks, NUL, multiple addresses and oversize values in addresses and template parameters before recording a message.

### Requirement 10: Throttling and abuse resistance

**User Story:** As the founder, I want to stop email floods, protect other people's recovery ability, avoid revealing which accounts exist, and cap provider use.

#### Acceptance Criteria

10.1 [FR-EMAIL-008] THE Email Service SHALL allow at most five accepted messages per recipient address per hour for each message class, counted separately per class, and SHALL record excess requests as THROTTLED without sending. The limit SHALL hold exactly under concurrent requests for the same address.
10.2 [FR-EMAIL-014] WHEN the caller supplies a requester key (for example a hashed network address or account id), THE Email Service SHALL also limit messages per requester per hour per class, so one source cannot spread a flood over many recipients. The limit SHALL hold exactly under concurrent requests from the same requester.
10.3 [FR-EMAIL-015] THE Email Service SHALL apply a global hourly cap per class, configurable, so that distributed abuse cannot consume unlimited provider capacity, and SHALL never apply the notification cap to security messages. The global cap is a soft cap: it is not serialized, so concurrent requests may exceed it by at most the number of enqueue transactions open at the same moment minus one, which the database connection pool bounds. It protects provider capacity and is not a security boundary.
10.4 [FR-EMAIL-016] THE Email Service SHALL return an outcome object that never throws for throttling, so callers can respond identically whether or not an account exists, and SHALL document that callers must do so.
10.5 [FR-EMAIL-017] THE Email Service SHALL count only accepted messages toward a limit, so repeated throttled requests do not extend the lock-out, and a flood of one class SHALL NOT use up another class's allowance.

### Requirement 11: Provider failure handling

**User Story:** As an operator, I want a provider outage to pause sending instead of burning every queued message's retries.

#### Acceptance Criteria

11.1 [FR-EMAIL-009] WHEN the provider rejects a message permanently, THE Email Sender SHALL mark it FAILED without retry, and WHEN it fails temporarily or times out, THE Job Worker SHALL retry per criterion 3.2.
11.2 [FR-EMAIL-010] WHEN a configured number of consecutive temporary failures occurs, THE Email Sender SHALL pause sending for a configured time, defer jobs without counting attempts, and resume after one successful probe.

### Requirement 12: Sensitive data protection

**User Story:** As a user, I want my address and tokens kept only as long as they are needed and never written to logs.

#### Acceptance Criteria

12.1 [SEC-EMAIL-001] THE application SHALL NOT write recipient addresses, template parameters, tokens, message bodies or provider error text containing them to logs, metrics, exceptions or URLs. Logs identify messages by id only.
12.2 [SEC-EMAIL-002] WHEN a message reaches any terminal state, including permanent failure, BLOCKED, THROTTLED and SUPPRESSED, THE Email Service SHALL remove the recipient address and the parameters from the database.
12.3 [SEC-EMAIL-003] THE Job Worker SHALL redact addresses and long tokens from stored error summaries and cut them to 500 characters.
12.4 [SEC-EMAIL-004] THE SMTP credentials and the hash secret SHALL come from environment variables or a secret store, never from the repository, logs or fixtures.
12.5 [SEC-EMAIL-006] THE email templates SHALL escape every value placed into HTML.
12.6 [SEC-EMAIL-007] THE application SHALL expose no HTTP endpoint that enqueues, lists or requeues jobs or messages.

### Requirement 13: Domain-independent configuration

**User Story:** As the founder, I want no domain baked into code, because the production domain is not chosen yet.

#### Acceptance Criteria

13.1 [FR-CONF-001] THE sender address and display name SHALL be configuration, with no default outside the local profile.
13.2 [FR-CONF-002] THE link base URL used in emails SHALL be configuration that defaults to the public base URL, SHALL be https in production, and SHALL be built by one helper that rejects path traversal and unencoded input.

### Requirement 14: Observability

**User Story:** As an operator, I want to see queue health and failures without reading personal data.

#### Acceptance Criteria

14.1 [OBS-001] THE application SHALL publish metrics for jobs enqueued, started, succeeded, retried, dead and unhandled by type, queue depth by status, age of the oldest runnable job, claim and run durations, email outcomes and circuit breaker state, with no personal data in labels.
14.2 [OBS-002] THE application SHALL write structured log lines with job id, type, attempt and outcome, at WARN for retries and ERROR for DEAD.
14.3 [OBS-003] THE application SHALL log a warning and expose a metric when a job becomes DEAD and when the oldest runnable job is older than a configured threshold, and its health indicator SHALL be DOWN only when the poller thread has stopped.

### Requirement 15: Performance, resilience and scope limits

**User Story:** As the founder, I want the queue to stay cheap and bounded on a small server.

#### Acceptance Criteria

15.1 [NFR-PERF-001] THE enqueue path SHALL be bounded and indexed, and its measured 95th percentile SHALL be reported. The requirement is three logical limits (recipient, requester, global; criteria 10.1 to 10.3). Using one indexed COUNT query for each is an implementation choice, not a requirement, and may be merged into fewer round trips if a measurement shows a benefit. In the normal path the work added to the caller's transaction is: up to two advisory locks (address and requester, taken in ascending key order), one lookup by idempotency key, up to three indexed COUNTs and two INSERTs (message and job). In the exceptional path, where a concurrent transaction claims the same idempotency key between the lookup and the INSERT, there is one further lookup of the key after the INSERT waits for that transaction. The exceptional path is exercised by `EmailIdempotencyConflictTest`. (History: the first wording said "one COUNT", which contradicted criteria 10.1 to 10.3; it was then reworded to three COUNTs and one lookup, which omitted the exceptional path. Founder review of Task 3 asked for this split.)
15.2 [NFR-PERF-002] TWO workers SHALL process at least 50 trivial jobs per second on the baseline machine, measured and reported as a regression floor and not a capacity claim.
15.3 [NFR-PERF-003] THE claim, cleanup and throttle-count queries SHALL use indexes, shown by `EXPLAIN ANALYZE` on at least 100,000 rows, and an idle poll SHALL cost one lightweight query per interval.
15.4 [NFR-REL-001] Workers SHALL hold a database connection only while claiming or completing a job, and the worker count SHALL stay below the connection pool size.
15.5 [NFR-REL-002] AFTER an abrupt process kill, pending and in-flight jobs SHALL resume without manual action within one lease period.
15.6 [NFR-ARCH-001] THE feature SHALL add no service other than the optional local mail catcher, and SHALL not implement any rating, moderation, business, identity or notification-preference feature.

## Failure states to cover

Handler throws; handler hangs (lease expires); database unavailable during claim or complete; two nodes claiming; clock skew between application and database; poison payload; provider down for hours; provider returns success but the connection drops; recipient blocked or throttled; configuration invalid; queue full of failed jobs (backoff, not starvation); restart during a retry wait; repeated reset requests aimed at one victim; requests for many different recipients from one source.

## Traceability (requirement ID to criterion and test)

Each row names the test classes that prove the criterion. A criterion without a passing test or a recorded measurement means the task is not complete. Where a criterion is proven only partly, the row says what was not run. Test class names are in `backend/src/test/java/app/buildloft/{jobs,email}`.

| ID | Criterion | Proven by |
|---|---|---|
| FR-JOB-001 | 1.1 | `JobQueueTest` (rollback leaves no job, no transaction is rejected) |
| FR-JOB-002 | 1.2 | `JobQueueTest` (32 concurrent enqueues of one key leave one row) |
| FR-JOB-012 | 1.3 | `JobQueueTest` (future run time on the database clock) |
| FR-JOB-003 | 2.1 | `JobsPropertiesTest`, `JobWorkerTest` |
| FR-JOB-004 | 2.2 | `JobRepositoryTest` (one claimant), `JobWorkerConcurrencyTest` (8 workers, 2,000 jobs, each once) |
| FR-JOB-010 | 2.3 | `JobWorkerTest` (unhandled types untouched, strict mode) |
| FR-JOB-005 | 3.1 | `JobRecoveryTest`, `JobRepositoryTest` (exhausted job parked, not rerun) |
| FR-JOB-006 | 3.2 | `BackoffPolicyTest`, `JobWorkerTest`, `SendEmailHandlerTest` |
| FR-JOB-007 | 3.3 | `JobWorkerTest` (permanent failure, cap, unclassified failure retried) |
| FR-JOB-008 | 3.4 | `JobQueueTest` (requeue moves only DEAD jobs) |
| FR-JOB-013 | 3.5 | `JobRepositoryTest`, `JobRecoveryTest` (stale result rejected) |
| FR-JOB-009 | 3.6 | `JobShutdownTest` |
| FR-JOB-014 | 3.7 | `docs/engineering/jobs-and-email.md` (documentation review) |
| FR-JOB-011 | 4.1 | `JobCleanupTest` (7 and 30 days, bounded batches), `EmailRetentionTest` (14 days) |
| FR-EMAIL-001 | 5.1 | `EmailEnqueueTest` (provider never called while enqueueing, latency target) |
| FR-EMAIL-012 | 5.2 | `SendEmailHandlerTest` (no transaction, no connection held), `JobWorkerTest` |
| FR-EMAIL-002 | 6.1 | `EmailPropertiesTest`, `EmailStartupGuardTest`, `SendEmailHandlerTest` (none and recording), `SmtpEmailSenderTest`, `MailpitEndToEndTest` (smtp), `LoggingEmailSenderTest` (log) |
| FR-EMAIL-011 | 6.2 | `MailpitEndToEndTest`, `MailpitProfileTest`, compose profile started and checked by hand (healthy, loopback ports) |
| FR-EMAIL-013 | 6.3 | `EmailProductionGuardTest`, `EmailStartupGuardTest`, `MailpitProfileTest`, compose file review (no production deployment files exist yet) |
| FR-EMAIL-003 | 7.1 | `RecipientPolicyTest`, `SendEmailHandlerTest`, `MailpitEndToEndTest` (blocked address never reaches SMTP) |
| SEC-EMAIL-005 | 7.2 | `SendEmailHandlerTest` (none provider), `EmailPropertiesTest` (default is none) |
| SEC-EMAIL-008 | 7.3 | `EmailProductionGuardTest`, `EmailStartupGuardTest` (real configuration refuses to start) |
| FR-EMAIL-004 | 8.1 | `EmailEnqueueTest`, `SendEmailHandlerTest`, `MailpitEndToEndTest`, `EmailIdempotencyConflictTest` (the exceptional path, forced deterministically), `EmailConcurrencyMeasurementTest` (10, 25 and 50 concurrent identical keys) |
| FR-EMAIL-005 | 8.2 | `docs/engineering/jobs-and-email.md`, `SendEmailHandlerTest` (documented duplicate case) |
| FR-EMAIL-006 | 9.1 | `EmailEnqueueTest`, `SendEmailHandlerTest` |
| FR-EMAIL-007 | 9.2 | `AddressValidatorTest`, `EmailEnqueueTest` (invalid requests), `EmailLogLeakTest` (key with an address) |
| FR-EMAIL-008 | 10.1 | `EmailEnqueueTest` (sixth message throttled, per class), `EmailConcurrencyMeasurementTest` (exact at 10, 25 and 50 concurrent requests, also one below the limit) |
| FR-EMAIL-014 | 10.2 | `EmailEnqueueTest` (one requester cannot spread a flood), `EmailConcurrencyMeasurementTest` (exact under concurrency, no deadlock with crossed address and requester combinations) |
| FR-EMAIL-015 | 10.3 | `EmailEnqueueTest` (global cap, security messages not blocked by the notification cap), `EmailConcurrencyMeasurementTest` (overshoot measured and asserted within the documented bound) |
| FR-EMAIL-016 | 10.4 | `EmailEnqueueTest` (every outcome does the same kind of work, nothing thrown) |
| FR-EMAIL-017 | 10.5 | `EmailEnqueueTest` (throttled attempts do not extend the lock-out, 20 concurrent requests stay at the limit) |
| FR-EMAIL-009 | 11.1 | `SendEmailHandlerTest`, `SmtpEmailSenderTest`, `MailpitEndToEndTest` (refused connection is temporary) |
| FR-EMAIL-010 | 11.2 | `CircuitBreakerTest`, `SendEmailHandlerTest` |
| SEC-EMAIL-001 | 12.1 | `EmailLogLeakTest` (checked to fail when the sanitizer is removed), `JobWorkerTest`, `JobMetricsTest` |
| SEC-EMAIL-002 | 12.2 | `EmailRetentionTest`, `EmailEnqueueTest`, `SendEmailHandlerTest` |
| SEC-EMAIL-003 | 12.3 | `ErrorSanitizerTest`, `EmailLogLeakTest` (stored `last_error`) |
| SEC-EMAIL-004 | 12.4 | pattern scan of tracked and new files (only placeholders and fake test values found), `EmailPropertiesTest` (secrets not printed), `.env` ignored |
| SEC-EMAIL-006 | 12.5 | `EmailTemplatesTest` |
| SEC-EMAIL-007 | 12.6 | `NoQueueEndpointTest` |
| FR-CONF-001 | 13.1 | `EmailPropertiesTest`, `EmailStartupGuardTest` |
| FR-CONF-002 | 13.2 | `EmailLinksTest`, `EmailProductionGuardTest` |
| OBS-001 | 14.1 | `JobMetricsTest`, `EmailEnqueueTest` (outcome counters) |
| OBS-002 | 14.2 | `JobWorkerTest` (WARN for retry, ERROR for dead) |
| OBS-003 | 14.3 | `JobMetricsTest`, `JobsHealthIndicatorTest` |
| NFR-PERF-001 | 15.1 | measurement in `docs/engineering/jobs-and-email.md` and the Task 3 report (both paths: with and without a requester key); `EmailEnqueueTest` enforces a latency bound; `EmailIdempotencyConflictTest` for the exceptional path |
| NFR-PERF-002 | 15.2 | `JobWorkerConcurrencyTest` (regression floor), measurement in the report |
| NFR-PERF-003 | 15.3 | `JobCleanupTest` (plans at 100,000 rows), `EXPLAIN ANALYZE` of the throttle queries in `docs/engineering/jobs-and-email.md` |
| NFR-REL-001 | 15.4 | `JobWorkerConcurrencyTest` (pool and connection assertion), `JobsPropertiesTest` |
| NFR-REL-002 | 15.5 | `JobRecoveryTest` (simulated crash), `ProcessKillRecoveryTest` (a real child process killed with `destroyForcibly` mid-send; a second process finished everything after the lease expired) |
| NFR-ARCH-001 | 15.6 | dependency diff (`spring-boot-starter-mail`, `angus-mail`), review of the package list |
