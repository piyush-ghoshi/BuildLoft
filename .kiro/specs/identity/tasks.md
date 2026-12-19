# Implementation Plan: identity (Task 4)

## Overview

**Gate 3, presented for founder approval, 2026-12-19.** It implements [requirements.md](requirements.md) and [design.md](design.md), both conditionally approved (DEC-025) and reconciled. Nothing is implemented. No code, migration or dependency exists until this plan is approved.

How the plan works:

- Thirteen tasks, each a pushable increment with its own tests and a report (testing rules: task IDs, files, tests run, security and performance findings, open issues, status, next task). Following the product rules, each task waits for the founder's go-ahead unless the founder authorizes running a sequence.
- Each task pushes its code, migrations and tests together, so a migration becomes immutable only after the code that uses it passes. `PushedMigrationsTest` is extended in the same change. CI runs on every push with implementation changes.
- Dependencies are added in the task that first needs them, checked against the Spring Boot 4.2.1 dependency management, and covered by the dependency scan.
- A box is checked only when the code exists and its listed tests pass locally and in CI.
- Estimates are engineering hours for one person, including tests and the task report. They are estimates, not measurements. Total: about 160 hours, roughly 6 weeks at 28 hours a week, about 7 weeks with a 20 % contingency.

Each task lists: objective, dependencies, acceptance criteria, required tests, security implications, performance implications, completion evidence, estimate.

## Tasks

- [x] 1. Security foundation and configuration
  - Objective: put Spring Security in front of every endpoint with deny by default, CSRF for a same-origin SPA, security headers, JSON error responses, the trusted-proxy rule, and the identity configuration with its production guard, without changing current behavior for existing endpoints
  - Depends on: nothing
  - Acceptance: every mapped endpoint has a declared access rule; health, feature flags and SPA static files stay public; state-changing requests need the CSRF header; no anonymous request creates an HTTP session; 401 and 403 answer with the standard error contract; Tomcat honors forwarded headers only from the configured proxy; the production guard refuses each unsafe setting it can check at this stage; all existing tests still pass (only documented CSRF adjustments)
  - Tests: endpoint-rule test (fails for an undeclared endpoint); CSRF accept and reject; headers present; real embedded server tests for trusted proxy, spoofed header, IPv4, IPv6 and a misconfigured proxy; production guard cases; no admin capability exists
  - Security: the change with the widest reach in Task 4, because it touches every endpoint; reviewed line by line
  - Performance: filter-chain overhead on existing endpoints measured with the existing k6 smoke run against the baseline
  - Evidence: report with the endpoint rule table, test results, k6 comparison, dependency diff (`spring-boot-starter-security`, `spring-security-test`), CI and dependency scan green
  - Estimate: 10 h
  - _Requirements: 4.6, 4.9, 7.1, 7.7, 7.8, 8.7, 8.8, 14.5, 14.6, 15.1_

- [x] 2. Account schema, security events and current account
  - Objective: create the account, policy record and security event tables, the account repository, the event recorder with its retention, the `CurrentAccount` type and the test helper skeleton
  - Depends on: 1
  - Acceptance: migration appended and pinned on push; unique case-insensitive email with a database constraint; check that verified accounts have no deletion time; no role column; events never hold a password, token, address or session identifier; event retention 90 days and network key 7 days in bounded batches; security events survive account deletion without the account link
  - Tests: constraints on real PostgreSQL (uniqueness, concurrent inserts of one address, checks, cascades); event content scan; retention batches; migration pin test extended
  - Security: defines where personal data lives; review the column list against 10.4
  - Performance: `EXPLAIN ANALYZE` of the account lookup by email and by id, and of the retention selections, at 100,000 rows
  - Evidence: report, plans, CI green
  - Estimate: 8 h
  - _Requirements: 1.2, 10.1, 10.2, 10.4, 10.5, 10.6, 12.1, 12.4, 13.1, 13.2, 13.3, 13.4_

- [ ] 3. Password policy, blocklist and measured Argon2id hashing
  - Objective: implement the length and Unicode rule with a fixture shared with the frontend, the exact-match candidate checks, the licence-verified blocklist, the Argon2id hasher with explicit parameters and rehash, and the permit pool with a bounded waiting queue, then benchmark and fix its limits
  - Depends on: 1
  - Acceptance: blocklist selection record written (source, licence, availability, coverage, count, filter, date, update policy, memory, limitations) **before** any list is bundled; if no licence permits bundling, the task stops and asks the founder; parameters 19456 KiB, 2, 1 and refused below in production; benchmark at 1, 2, 4 and 8 concurrent hashes, cold and warm, with CPU clock recorded; N, M and W chosen from it and documented; refusal at the queue bound and at the wait bound; no connection held while hashing or waiting
  - Tests: shared fixture (combining marks, emoji, full-width, control characters, 15 and 128 boundaries); candidate checks with no substring rejection; rehash on parameter change; permit, queue and wait behavior under concurrency; connection pool sampled during hashing; unrelated request latency during a hashing burst
  - Security: the central defense against offline cracking; parameters never weakened
  - Performance: the benchmark is this task's main output (CPU, heap and process memory, memory per extra hash, latency percentiles, connections, unrelated-request latency, behavior at the limit)
  - Evidence: benchmark table, blocklist record, chosen limits with reasoning, dependency diff (`bcprov-jdk18on`), CI green
  - Estimate: 14 h
  - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8_

- [ ] 4. Throttling, network keys, protected mode and recovery grants
  - Objective: implement the two-window counters, the network and account keys, the layered limits, known networks, protected mode, the recovery-grant store and check, and the startup check of the email allowances
  - Depends on: 2
  - Acceptance: migration for throttle, known-network and recovery-grant tables appended and pinned; at most L admitted in any interval of length w; email-class ceilings count admitted requests only; no row shared by all requests; refusals are immediate with retry-after; the application refuses to start when an endpoint ceiling exceeds 80 % of its class's requester cap or the per-address sums break 8.16; grants are stored as hashes, single use, bound to version, burned after three failures
  - Tests: property test of the two-window bound with random arrivals and boundary bursts; exactness at 10, 25 and 50 concurrent requests; distributed guessing bound; known-network exemption; grant validity, expiry, burn and invalidation; class isolation; startup configuration check
  - Security: wrong thresholds either lock users out or invite guessing; every value is configuration with its reasoning
  - Performance: counter statement latency and lock waits under concurrency; `EXPLAIN ANALYZE` of the counter and cleanup statements
  - Evidence: report with the property-test result, concurrency table, plans, CI green
  - Estimate: 12 h
  - _Requirements: 8.1, 8.3, 8.4, 8.5, 8.9, 8.10, 8.13, 8.14, 8.16_

- [ ] 5. Token lifecycle and email integration
  - Objective: implement derived tokens with key rotation and revocation, the token table and its rules, issue-only-when-queued, the five identity templates, and the additive Task 3 changes (ACCOUNT_NOTICE, render-time suppression, fragment links, caps)
  - Depends on: 2
  - Acceptance: migrations for the token table and the message-type constraint appended (V2 untouched and pinned); no usable secret in `email_message`, job payloads, dead jobs, logs or events; same link on every delivery; issuance never retires the other purpose; the oldest beyond five retired only after a queued message; render-time check suppresses obsolete messages; key rotation, revocation and missing keys behave as designed; all Task 3 tests still pass unchanged
  - Tests: derivation and constant-time check; forged, unknown-key and revoked-key tokens; concurrent use of one token; five-token cap; throttled, suppressed and duplicate outcomes leave tokens alone; duplicate delivery; delayed delivery after expiry, retirement, account deletion, revocation and key removal; secret scan of every store; Mailpit rendering of each template
  - Security: the design's main secret-handling decision; reviewed against Property 3 and Property 16
  - Performance: render-time check adds one indexed read per identity email; measured
  - Evidence: report, secret scan output, CI green
  - Estimate: 14 h
  - _Requirements: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.7, 9.8, 9.10, 9.11, 9.12, 9.13, 9.14, 13.5_

- [ ] 6. Sessions, logout operations and authorization primitives
  - Objective: add Spring Session JDBC with plain attributes, the per-request account read, absolute and idle lifetimes, fixation protection, the three logout operations, session cleanup, and the restricted and unrestricted authorization primitives
  - Depends on: 2
  - Acceptance: session tables from an appended migration with automatic initialization off; no serialized security context; disabled, missing, expired-unverified and version-mismatched sessions refused on the next request; absolute lifetime not extended by activity; three logout operations distinct; anonymous requests create no session row; restricted allow-list exactly as specified; `EMAIL_NOT_VERIFIED` and `POLICY_ACCEPTANCE_REQUIRED` from a stand-in endpoint in test code; Spring's scheduled cleanup off and our retention task on
  - Tests: cookie attributes; idle and absolute expiry with a controlled clock; each logout; disabled and version-mismatch refusal; anonymous-request row count; restricted and unrestricted rules; test helper signs in as unverified, verified, policy-pending and disabled accounts
  - Security: every later authorization check depends on this task; reviewed against Property 5, 6, 7, 11 and 14
  - Performance: session read overhead (session load plus account read) and session write overhead (last-access update) measured per request against the baseline
  - Evidence: report with the overhead numbers, dependency diff (Spring Session JDBC), CI green
  - Estimate: 12 h
  - _Requirements: 4.1, 4.3, 4.4, 4.5, 4.8, 7.2, 7.3, 7.4, 7.6, 12.2, 12.3_

- [ ] 7. Sign-up and login
  - Objective: implement sign-up with policy records, the challenge extension point and closed registration, and login with the dummy hash, rehash, known networks and protected mode, following the order "throttle, cheap checks, hash, short transaction, enqueue last"
  - Depends on: 3, 4, 5, 6
  - Acceptance: identical status, body and work for new and existing addresses, both counted as VERIFICATION; no session at sign-up; hashing outside any transaction; `enqueue` last; login fixation protection; identical failures for wrong password, unknown, disabled and expired-unverified accounts; unverified login restricted
  - Tests: concurrent sign-up for one address; enumeration equality with a timing tolerance; pool sampled during hashing; closed registration and placeholder-policy guard; rehash; protected-mode refusal and known-network pass
  - Security: enumeration and guessing defenses meet real endpoints here
  - Performance: cold and warm sign-up and login latency; connections in use during authentication
  - Evidence: report with latency and timing-equality tables, CI green
  - Estimate: 14 h
  - _Requirements: 1.1, 1.3, 1.4, 1.5, 1.6, 1.7, 4.2, 4.7, 8.2_

- [ ] 8. Email verification, pre-registration protection and unverified expiry
  - Objective: implement verification with email and password, "not me", resend, scanner safety, the fixed deletion time, the single expiry warning, transactional deletion and inline deletion on re-registration
  - Depends on: 7
  - Acceptance: every branch of the pre-registration scenario and the honest case pass end to end; a wrong email or password does not consume the token; no `GET` changes state; deletion time never extended; exactly one warning per account across retries and concurrent runs; deletion and verification correct in both orders; sessions, tokens, grants and records removed; pending messages suppressed; the address can be registered again
  - Tests: pre-registration branches (a) to (f) and the honest case; concurrent and repeated token use; scanner replay; expiry versus verification with latches in both orders; warning idempotency; re-registration over an expired account; Mailpit for verification, already-registered and warning emails
  - Security: closes the pre-registration attack; reviewed against Property 1, 12 and 18
  - Performance: maintenance batch cost with `EXPLAIN ANALYZE` at 100,000 accounts
  - Evidence: report, CI green
  - Estimate: 12 h
  - _Requirements: 1.8, 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8, 2.9, 2.10, 2.11, 2.12_

- [ ] 9. Password reset, recovery, password change and policy re-acceptance
  - Objective: implement the reset request and completion with the recovery grant, the authenticated password change, the isolated security notice, and policy voiding and re-acceptance
  - Depends on: 8
  - Acceptance: the recovery sequence of 8.15 passes in full; reset ends every session and retires every token; change ends every other session and rotates the current one; credentials version rechecked inside each transaction; verification and reset correct in both orders; a forced notice failure leaves the password change committed; an unverified account recovered by reset is restricted until the policies are accepted
  - Tests: recovery sequence; both orders of verification and reset; two concurrent resets; login and reset race repeated; previous password and sessions refused; notice isolation; policy voiding and re-acceptance; change requires the current password; Mailpit for reset and password-changed emails
  - Security: the account-takeover and recovery paths; reviewed against Property 1, 5 and 10
  - Performance: reset and change latency cold and warm
  - Evidence: report, CI green
  - Estimate: 14 h
  - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 6.1, 6.2, 6.3, 6.4, 7.5, 8.14, 8.15, 9.9, 10.7_

- [ ] 10. Frontend authentication flows and accessibility
  - Objective: build the sign-up, login, check-email, verification, forgot, reset, policy and account-security screens with session state, the CSRF wrapper, password-manager-friendly forms, the show-password control, the shared password fixture, fragment handling and the restricted experience
  - Depends on: 9 (the screens can be started against the documented API after 7)
  - Acceptance: tokens and passwords never in storage or URL queries; fragment removed from history at once; no request before a button press on verify and reset pages; no referrer and no third-party resource there; keyboard and screen-reader use works; "email verified" wording; deletion date and restriction reason shown; bundle budgets kept or the change reported
  - Tests: component tests per form state; shared fixture; show-password control states; fragment removal; Lighthouse accessibility on the new routes; bundle and dependency checks
  - Security: client-side handling of tokens and passwords; no new dependency
  - Performance: per-route chunk sizes; Lighthouse on the new routes, cold and warm
  - Evidence: report with bundle and Lighthouse numbers, screenshots of each screen, CI green
  - Estimate: 18 h
  - _Requirements: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 11.7_

- [ ] 11. End-to-end and cross-flow integration
  - Objective: prove the whole feature through the real browser, the real server and Mailpit, and run the cross-cutting checks once more against the finished code
  - Depends on: 10
  - Acceptance: Playwright covers sign-up to verification, login, and reset to recovery login, reading the links from Mailpit; every email type through Mailpit; enumeration equality suite across sign-up, login, reset and resend; log capture and secret scan clean; deny-by-default and production-guard suites pass
  - Tests: as listed in acceptance
  - Security: final enumeration, secret and leak checks
  - Performance: CI duration of the Playwright job recorded; kept within a reasonable budget or split
  - Evidence: report, Playwright run in CI, dependency diff (Playwright), CI green
  - Estimate: 12 h
  - _Requirements: 10.3, 14.3, 14.4_

- [ ] 12. Capacity, concurrency and performance
  - Objective: run the shared-network acceptance scenario, the stress scenario and abusive traffic, measure authentication against the baseline, and revise the thresholds from evidence
  - Depends on: 9
  - Acceptance: the 100-user scenario passes with no legitimate refusal; the 250-user scenario reported with its degradation and its invariants asserted; distributed guessing, a sign-up flood and a reset flood reported; unrelated requests within 300 ms p95 during each; thresholds revised with the evidence; an authentication latency budget proposed only if the measurements justify it
  - Tests: the scenarios above, on the laptop, cold and warm separately, CPU clock recorded
  - Security: shows what an abuser can and cannot do at the configured values
  - Performance: all measurements of 14.1
  - Evidence: report with the measurement tables, updated threshold table, CI green
  - Estimate: 12 h
  - _Requirements: 8.6, 8.12, 14.1, 14.2_

- [ ] 13. Security review, documentation and final validation
  - Objective: walk the threat table and every correctness property against the evidence, write the identity operating guide, and close the task
  - Depends on: 11, 12
  - Acceptance: each property mapped to passing tests; residual risks recorded; identity guide covers token lifecycle and key procedures, thresholds with evidence, the blocklist record, recovery as tested, the Task 14 hand-off and the drafts dependency; decision log, risk register, roadmap, progress and current-state updated; full backend and frontend suites and CI green
  - Tests: full suites; secret scan; dependency scan
  - Security: final review
  - Performance: final comparison against the baseline
  - Evidence: Task 4 completion report
  - Estimate: 8 h
  - _Requirements: 8.11, 9.5, 14.5, 15.2, 15.3, 15.4_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1"] },
    { "id": 1, "tasks": ["2", "3"] },
    { "id": 2, "tasks": ["4", "5", "6"] },
    { "id": 3, "tasks": ["7"] },
    { "id": 4, "tasks": ["8"] },
    { "id": 5, "tasks": ["9"] },
    { "id": 6, "tasks": ["10", "12"] },
    { "id": 7, "tasks": ["11"] },
    { "id": 8, "tasks": ["13"] }
  ]
}
```

## Notes

- Recommended order for one engineer: 1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 10, 11, 13. Task 3 comes early because the hash cost is the largest unknown and sets the permit limits that sign-up and login depend on. Task 12 comes before the frontend because measured thresholds may change configuration that the end-to-end tests then rely on.
- Areas from the founder's list were combined where a separate task would not be independently testable: dependencies and configuration live in the task that first needs them; migrations ship with the code that uses them; security events and retention ship with the tables they clean; accessibility is part of the frontend task.
- If a measurement contradicts a provisional value, the value changes, not the test. If it contradicts an approved decision, the task stops and reports.
- No task sends real email, registers an external service, buys anything or deploys. Registration stays closed in production until approved policies exist.
