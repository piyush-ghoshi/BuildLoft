# Implementation Plan: email and background jobs infrastructure (Task 3)

## Overview

Approval: requirements and design conditionally approved by the founder on 2026-12-18 (DEC-016). Under DEC-003 this feature needs one combined requirements and design approval, so this task list is the working plan and does not need a separate gate. Each task runs its own tests before the next starts. Nothing here sends real email, buys anything or configures a domain.

A box is checked only when the code exists and its listed tests pass. The Task 3 report lists every test run and every check not run. Boxes were reset to unchecked on 2026-12-18 before any implementation started. They were ticked on 2026-12-18 after each task's tests passed (full backend suite: 194 tests, 0 failures). Task 6.3 was ticked after the push and the CI results (commit 6571a4f, all green).

## Tasks

- [x] 1. Database schema and job store
  - [x] 1.1 Write migration `V2__jobs_and_email.sql` with the `job` and `email_message` tables, constraints and indexes from the design
    - Include the `job_runnable` partial index, the unique dedupe index and the `email_terminal_scrubbed` constraint
    - _Requirements: 1.1, 1.2, 12.2_
  - [x] 1.2 Implement `JobQueue` and `JdbcJobQueue` enqueue, dedupe, delayed run time and requeue
    - Enqueue requires an active transaction
    - Tests on real PostgreSQL: rollback leaves no job, 32 concurrent enqueues of one key leave one row, future run time respected, requeue only from DEAD
    - _Requirements: 1.1, 1.2, 1.3, 3.4_
  - [x] 1.3 Implement the store operations: claim, complete, retry, dead, defer, release on shutdown and the reaper, each guarded by the lease token
    - Tests: a stale token changes nothing, a poison job goes DEAD at the cap, deferral gives the attempt back
    - _Requirements: 2.2, 3.1, 3.5_

- [x] 2. Worker, retries and recovery
  - [x] 2.1 Implement `JobsProperties` with startup validation
    - Invalid values stop startup and name the property; worker threads plus 2 must stay below the pool size
    - _Requirements: 2.1, 15.4_
  - [x] 2.2 Implement `BackoffPolicy` (full jitter, floor, cap, injectable random) and `ErrorSanitizer`
    - Tests for the delay bounds at every attempt and for redaction of addresses, URLs and long tokens
    - _Requirements: 3.2, 12.3_
  - [x] 2.3 Implement `JobWorker` with the poller thread, wake-up on completion, bounded pool, handler registry, lease watchdog and strict mode
    - Only handled types are claimed; unhandled types are counted
    - _Requirements: 2.1, 2.3, 3.2, 3.3, 3.5, 14.2_
  - [x] 2.4 Implement graceful shutdown and write the recovery tests
    - Simulated crash completes after the lease, an always-crashing job ends DEAD, shutdown returns leases without an attempt
    - _Requirements: 3.1, 3.6, 15.5_
  - [x] 2.5 Write the concurrency test: 8 workers and 2,000 jobs run exactly once, never concurrently with themselves, never above the pool size
    - _Requirements: 2.2, 15.4_

- [x] 3. Maintenance and visibility
  - [x] 3.1 Implement cleanup in bounded batches, metrics and the health indicator
    - Retention 7 days for succeeded and 30 days for dead jobs, configurable; metrics without personal data; health DOWN only when the poller stopped
    - _Requirements: 4.1, 14.1, 14.3_

- [x] 4. Email layer
  - [x] 4.1 Implement `EmailProperties`, the production guard and `EmailLinks`
    - Production refuses the log or recording provider, a missing hash secret, SMTP without TLS, loopback or Mailpit hosts and non-https base URLs
    - _Requirements: 6.1, 6.3, 7.3, 13.1, 13.2_
  - [x] 4.2 Implement `AddressValidator` and the template registry with HTML escaping and the `system.test` template
    - _Requirements: 9.2, 12.5_
  - [x] 4.3 Implement `EmailService.enqueue` with idempotency, suppression and throttling per class, requester and global
    - Advisory lock per address, accepted-only counting, outcome object that never throws for throttling
    - _Requirements: 5.1, 8.1, 9.1, 10.1, 10.2, 10.3, 10.4, 10.5_
  - [x] 4.4 Implement `RecipientPolicy` and the senders: none, recording, logging, SMTP
    - _Requirements: 6.1, 7.1, 7.2_
  - [x] 4.5 Implement `SendEmailHandler`, the circuit breaker, scrub on every terminal state and email retention
    - No transaction or connection held during the provider call; permanent versus temporary failure mapping
    - _Requirements: 4.1, 5.2, 11.1, 11.2, 12.2_

- [x] 5. Local testing and end to end
  - [x] 5.1 Add the Mailpit compose profile, the `mailpit` Spring profile, `.env.example` placeholders and README steps
    - Loopback only, started on request, absent from production
    - _Requirements: 6.2, 6.3_
  - [x] 5.2 Write the Mailpit end-to-end test using Testcontainers
    - _Requirements: 6.2_
  - [x] 5.3 Write the log-leak test and the test that no HTTP endpoint exposes the queue
    - _Requirements: 12.1, 12.6_

- [x] 6. Measure, document and verify
  - [x] 6.1 Measure enqueue latency, two-worker throughput and `EXPLAIN ANALYZE` of claim, cleanup and throttle queries at 100,000 rows
    - _Requirements: 15.1, 15.2, 15.3_
  - [x] 6.2 Write `docs/engineering/jobs-and-email.md` and update the decision log, risk register, roadmap, progress and current-state documents
    - State at-least-once processing and the duplicate-delivery window
    - _Requirements: 3.7, 8.2_
  - [x] 6.3 Run the full backend and frontend suites, push, read the CI results, and write the Task 3 report with passed, failed and unexecuted checks
    - _Requirements: 15.6_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2", "2.1", "2.2"] },
    { "id": 2, "tasks": ["1.3", "4.2"] },
    { "id": 3, "tasks": ["2.3", "4.1"] },
    { "id": 4, "tasks": ["2.4", "2.5", "3.1", "4.3", "4.4"] },
    { "id": 5, "tasks": ["4.5", "5.1"] },
    { "id": 6, "tasks": ["5.2", "5.3"] },
    { "id": 7, "tasks": ["6.1", "6.2"] },
    { "id": 8, "tasks": ["6.3"] }
  ]
}
```

## Notes

- Work is done in the wave order above, one task at a time. Task 3 is not allowed to start Task 4 (identity) or any rating, moderation, business or identity feature.
- Requirement IDs and the tests that prove them are in the traceability table of `requirements.md`.
- If a test fails, the code is fixed. Tests and thresholds are not weakened to pass.
- A material change to the approved design (queue technology, retention, throttling policy, delivery safety) is reported before it is implemented.
