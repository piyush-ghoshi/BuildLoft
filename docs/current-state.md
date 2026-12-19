# Current state

One page. Read this first, then the decision log for detail. Updated at the end of every task. Last updated: 2026-12-19, Task 4 subtask 4 (throttling, network keys, protected mode, recovery grants) implemented and verified locally, CI pending; next is Batch B subtask 5. If this page and the decision log disagree, the decision log wins; fix this page.

## Where we are

| | |
|---|---|
| Stage | Creator pilot, foundations (Tasks 1 to 3 of the roadmap) |
| Active task | **Task 4, identity. Batch A (subtasks 1, 2, 3) COMPLETED and ACCEPTED subject to targeted corrections (DEC-027, 2026-12-19); Batch A corrections IMPLEMENTED: email delivery casing 429b5c0 (V4), hashing floor in every environment 727473c, CSRF Strict compatibility verified at the HTTP level 81e5902 (no flow needs Lax; browser check in subtask 11), malformed forwarded addresses refused with 400 8b47bba; 328 backend tests pass locally (`clean verify`); CI on them pending. Batch B (subtasks 4, 5, 6) AUTHORIZED, to run sequentially after the corrections without approval between them. Subtask 4 IMPLEMENTED: 9f2882b with migration `V5__identity_throttling.sql` (pinned, append-only once pushed); 380 backend tests pass locally (`clean verify`); CI pending. Batch C not authorized.** Implementation commits and the commits CI ran on (DEC-027 evidence rule): subtask 1 (security foundation) 491ff59, CI on 6fd7ac0; subtask 2 (account schema, security events, current account) 660f385 with migration `V3__identity_accounts.sql` (pinned, append-only), CI on 8eb9f93; subtask 3 (password policy, blocklist, Argon2id benchmark) 19fefe3, CI and Performance on 405f6a8, whose dependency scan (run 50426008044) was an infrastructure failure (Maven Central HTTP 429, scanner did not execute, incomplete), then completed successfully on 95affaf (run 50426920188; tree = 19fefe3 plus docs only). Password blocklist: Option A temporarily (DEC-028, [password-blocklist.md](engineering/password-blocklist.md)); permit pool N=2, M=4, W=2 s confirmed provisionally as development-machine values (DEC-029, [password-hashing.md](engineering/password-hashing.md)). Summary in "Task 4 Batch A founder review" and "Task 4 Batch A completed" in [progress.md](progress.md); [tasks.md](../.kiro/specs/identity/tasks.md). Gates 1, 2 and 3 approved at 8a9cc08 (DEC-026) |
| Last approved and closed task | Task 3 (DEC-023, 2026-12-19) |
| Next authorized action | Batch B subtask 5 (token lifecycle and email integration), then 6, one at a time, each with its own report (DEC-027). Check CI on the subtask 4 commits first. Batch C (7, 8, 9, 12) is not authorized; Batch D (10, 11, 13) waits for approval after Batch C. Still not authorized: deployment, purchases, paid services, real email, global installs, editing pushed migrations, destructive operations on non-test data, roadmap features, architecture changes outside the design |
| Production status | Nothing is deployed, no domain exists, no email provider exists, no money has been spent |

## Completed tasks

| Task | What exists |
|---|---|
| 1 | Docs, decision log, steering, preflight |
| 2a | Spring Boot 4 and React skeleton, error contract, feature flags, validated configuration |
| 2b | Flyway, PostgreSQL 18 through Testcontainers, GitHub Actions CI, dependency scanning |
| 2c | Performance harness (Lighthouse CI, k6), bundle and dependency checks, hosting evaluation, local backup and restore rehearsal |
| 3 | PostgreSQL job queue, email layer, Mailpit local testing, 201 backend tests, concurrency and real process-kill tests. COMPLETED 2026-12-19 |

## Approved decisions that shape current work

| ID | In one line |
|---|---|
| DEC-003 | Full three-gate approval for auth, ownership, ratings, payments, AI and privacy, and major schema changes. One combined approval for other features |
| DEC-010 | Rating math: detail still PROPOSED, needs your sign-off before Task 14 |
| DEC-015 | Hosting: Indian-region VPS (Vultr Mumbai leading, DigitalOcean Bangalore fallback). PROVISIONAL. The paid trial is deferred and needs a separate financial approval |
| DEC-016 | Email and jobs: PostgreSQL queue, 7 and 30 day job retention, 14 day email metadata, 5 emails per address per hour to start, Mailpit locally. Production sender domain, provider and DNS deferred. Condition (compare db-scheduler) met |
| DEC-017 | Independent brand and domain, bought later. Every domain-dependent value is configuration |
| DEC-018 | Email-verified users can rate. Owners and confirmed contributors cannot rate that project. Suspicious patterns go to human review |
| DEC-019 | Business discovery and consent-based contact are free. Only publishing business requirements is paid, later. A paid contact fee is REJECTED |
| DEC-020 | You are the primary moderator. Role-based access, audit log, appeals |
| DEC-021 | Email verification, identity verification, ownership evidence and reputation are separate. Say "email verified", never plain "verified" |
| DEC-022 | Task 2c closed, with checkpoints for later tasks |
| DEC-023 | Task 3 COMPLETED. The global email cap is soft for the pilot; recompute its bound when pool size, instance count or enqueue transaction behavior changes. Limitations kept with checkpoints (real provider, multi-instance, larger workloads, database and power-loss recovery, migration interruption, global throttle accuracy, hosting validation) |
| DEC-024 | Task 4 identity decisions D-01 to D-13: Spring Security with Spring Session JDBC, Argon2id (19 MiB, 2, 1), 15 to 128 character passwords with a local blocklist, login before verification with restricted permissions, 2 hour idle and 14 day absolute sessions, layered throttling with no permanent lockout, Caddy as one trusted proxy, no CAPTCHA, 18+ provisional with versioned policy records, 90 and 7 day event retention, password-change notices, social login and passkeys deferred |
| DEC-025 | D-14 to D-17 approved; Task 4 Gates 1 and 2 conditionally approved; corrections A to F reconciled (recovery grant, token rules, policy re-acceptance, hashing benchmark, blocklist licence, render-time suppression and key rotation); email allowances reconciled (two-window ceilings at most 80 % of requester caps; reset requester cap 75) |
| DEC-026 | Task 4 Gates 1, 2 and 3 approved at 8a9cc08; the reconciled specs are the baseline. Batch execution: Batch A (1, 2, 3) authorized; Batches B, C and D each need approval after the previous batch report. Still not authorized: deployment, purchases, paid services, real email, global installs, editing pushed migrations, destructive operations on non-test data, roadmap features, architecture changes outside the design |
| DEC-027 | Batch A accepted subject to targeted corrections; Batch B (4, 5, 6) authorized, sequential after the corrections; Batch C not authorized. Revised: email normalization (keep the accepted local-part casing for delivery, appended migration, V3 unchanged) and weak hashing parameters (minimum everywhere except isolated automated tests). SameSite=Strict CSRF cookie approved provisionally. CI evidence rule: implementation commits apart from CI commits; infrastructure failures apart from findings; "no known findings reported by the completed dependency scan at the time of execution", never "no vulnerabilities exist" |
| DEC-028 | Password blocklist Option A temporarily, Option D (deployment-supplied, outside Git) preferred later. Release requirement: an approved blocklist solution before public registration opens. No claim of comprehensive breached-password protection |
| DEC-029 | Argon2id limits N=2, M=4, W=2 s confirmed provisionally as development-machine values; RISK-032 open; hosting validation needs an explicit JVM memory budget; all queues stay bounded |

## Pending approvals and open questions

| Item | Needed before |
|---|---|
| Password blocklist release requirement (DEC-028): an approved solution with documented source, usage rights, provenance, coverage, update policy, integrity verification, memory requirements and failure behavior ([password-blocklist.md](engineering/password-blocklist.md), RISK-033) | Public registration (release gate G1) |
| SameSite=Strict CSRF cookie (DEC-027, provisional): verified at the HTTP level, no flow needs Lax; real-browser check is subtask 11 ([security.md](engineering/security.md)) | Confirmation of the provisional approval |
| Trusted proxy sends no `X-Forwarded-For` header: keep the proxy address (current) or refuse | Hosting validation |
| Task 4 Batch C (7, 8, 9, 12) approval after the Batch B report; then Batch D (10, 11, 13) after the Batch C report (DEC-026, DEC-027) | Subtask 7 |
| DEC-010 rating math sign-off | Task 14 |
| Paid hosting trial (financial approval) | Hosting validation, planned after Tasks 8 and 9 |
| Production domain and registrar purchase | Real email, deployment, production URLs |
| Identity verification method | Any identity verification feature (deferred) |
| Business-pilot unlock criteria | Any business feature |
| Throttle caps for requester and global limits (provisional) | Pilot |

## Deferred, deliberately

Real email provider, sending domain and DNS records. Real delivery of any email. Production deployment. Paid hosting trial. Identity verification. Business and marketplace features. AI analyzer. Payments. Image optimization requirements (checkpoint at Task 8). Interaction performance tests (checkpoint at the first interactive feature). Real-user performance metrics (checkpoint at the pilot).

## Top risks (full list: [risk-register.md](risk-register.md))

| ID | Risk | Owner task |
|---|---|---|
| RISK-027 | Throttled requests are stored 14 days, so a flood grows the email table until Task 4 adds rate limiting in front of `enqueue` | Task 4 |
| RISK-028 | Email proven against Mailpit only, not a real provider | Real delivery |
| RISK-016 | Backend start time on the dev laptop is unexplained (median about 9.5 to 10.5 s, worst 30 s) and unknown on a server | Hosting validation |
| RISK-018 | Hosting choice rests on documents, not a trial | Hosting validation |
| RISK-015 | Slow-network LCP is latency-bound with 20% headroom | Task 7 |
| RISK-023 | Own job queue: several nodes, a database kill and load beyond 2,000 jobs are untested (a real process kill is now tested) | Hosting validation |
| RISK-030 | The global email cap is soft: concurrent enqueues can exceed it by up to (transactions open at once - 1), at most 9 by default | Pilot |
| RISK-031 | Shared and carrier-NAT networks concentrate genuine users on one network key | Task 4 task 12, pilot |
| RISK-032 | Argon2id cost on the host is unknown; it sets authentication capacity. Laptop: about 28 to 30 hashes per second with N=2, 19.8 MiB per running hash | Task 4 subtask 12, hosting validation |
| RISK-033 | No password blocklist is bundled (Option A temporarily, DEC-028); an approved solution is required before public registration | Release gate G1 |
| RISK-024 | Sending domain not decided | Real delivery |

## Performance baselines (local laptop, not the host; no capacity claims)

| Measure | Value | Source |
|---|---|---|
| LCP slow network (400 ms RTT) | 2.01 s of 2.5 s | [performance-baseline.md](engineering/performance-baseline.md) |
| LCP mobile, desktop | 0.77 s, 0.21 s | same |
| Entry JS, all JS, CSS (gzip) | 87.2, 90.9, 2.8 KiB | same |
| API p95, trivial endpoints | 13.8 to 45 ms | same |
| Cold start, median | 9.5 s (20 runs, baseline); 10.5 s (5 runs, after Task 3) | same |
| Idle memory | about 200 to 210 MiB | same |
| Email enqueue p95 (own transaction, with commit) | 10.6 ms without a requester key, 9.5 ms with one (two locks, three counts) | [jobs-and-email.md](engineering/jobs-and-email.md) |
| Two workers, trivial jobs | 649 per second | same |
| Throttle counts at 100,000 rows | 0.03 to 0.46 ms warm | same |

## Technical debt and known gaps

- `RecordingEmailSender` is in the main source tree so later tasks can use it. The production guard refuses it.
- Metrics are collected in process but not exposed over HTTP. Only `/actuator/health` is exposed.
- `V2__jobs_and_email.sql` becomes append-only once pushed. Changes need `V3`.
- The circuit breaker state is per instance. Nothing was tested with more than one application instance (checkpoint: hosting validation).
- Requests that share an address or requester queue behind an advisory lock held until the caller's transaction ends. Callers keep `enqueue` last and call it once per transaction.
- No bounce, complaint or delivery-status handling.
- The failure path of the performance workflow was verified locally only, not on GitHub.
- Static asset cache headers and single-page-app fallback routing are still open (found in Task 2c).
- Backup restore proven on a 30 KiB database only.
- Task 4 subtask 1: trusted proxies are exact addresses, so the Caddy container needs a fixed address on the Docker network (deployment requirement, DEC-027). A forwarded address from the proxy that is not an IP literal is now refused with 400 (8b47bba), and Tomcat matches proxies by exact text, without DNS. `csrf.spa()` sets a CSRF cookie on every cookieless response, static files included (relevant to the open static caching item). HSTS uses the Spring Security default (subdomains included); review when the domain is chosen. `HEAD` on API paths now answers 404.
- Task 4 subtask 4: the throttles exist but no endpoint calls them until subtasks 7 to 9, so RISK-027 stays open. Production and staging need `BUILDLOFT_IDENTITY_NETWORK_HASHSECRET` (32 bytes or more, from the secret store); changing it resets every counter and known network. At a window boundary the two-window bound can be exceeded by requests of one key that are in flight across the boundary (covered by the 20 % margin of FR-ID-177). Thresholds are provisional until subtask 12. Recovery grants are bound to the browser by cookie only, not cryptographically to a device.
- Task 4 subtask 3: no password blocklist is bundled (Option A temporarily, DEC-028; an approved solution is a release requirement before public registration, RISK-033); the shared password fixture is read by the backend only until subtask 10; the hashing pool admits 6 simultaneous hash requests (2 running, 4 waiting) per instance, so a larger simultaneous burst gets 503 with Retry-After (measured again in subtask 12); the deployment must set the JVM heap explicitly, because a large heap limit lets concurrent hashing grow the process by up to 1.3 GiB.
- Task 4 subtask 2, corrected by DEC-027: `email_normalized` (whole address lowercased) is the unique, case-insensitive lookup key; `email_delivery` (V4) keeps the local-part casing accepted at registration, domain lowercased, and every account message goes to it, never to the address typed in a later request. No provider-specific transformation (dots and plus tags kept). A mailbox whose provider treats local-part case as significant is still one account per case-insensitive address. Rows created before V4 were backfilled with the lowercased form. `V3__identity_accounts.sql` and `V4__account_delivery_email.sql` are pinned and append-only. The test helper has no password or sign-in yet (subtasks 3 and 6). Clearing network keys rewrites rows (about 75 ms per 5,000-row batch).

## Latest verified results

| Check | Result | When |
|---|---|---|
| Backend, full suite (`mvnw -B -ntp clean verify`), Task 4 subtask 4 | 380 tests, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS, 6 min 23 s | 2026-12-19, local, tree of 9f2882b, JDK 21, PostgreSQL 18 in Testcontainers |
| Throttling (Task 4 subtask 4) | Two-window property: 120 trials, never more than L in any interval of length w. Concurrency at 10, 25, 50 requests: admitted exactly min(L, n), 0 errors, 0 deadlocks, p95 20 to 34 ms after the first round. Distributed guessing: 300 networks, 20 password verifications. Recovery grant: 1 of 20 concurrent uses succeeds. Upsert at 100,000 rows 0.30 to 0.37 ms on its primary key ([identity-throttling.md](engineering/identity-throttling.md)) | 2026-12-19, local laptop |
| Backend, full suite (`mvnw -B -ntp clean verify`), Task 4 Batch A corrections | 328 tests, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS, 6 min 11 s | 2026-12-19, local, tree of 8b47bba, JDK 21, PostgreSQL 18 in Testcontainers |
| GitHub Actions on 429b5c0 and eeaca91 | 429b5c0: CI failed once in the backend test step (run 50435664818); logs not readable without authentication; not reproducible locally (verify 304/304, reverse order, 10 random-order repetitions). eeaca91 (same tree plus a CI annotation step): CI passed (run 50439718939). Unexplained one-off, watched; the "Annotate failed tests" step names a failing test next time | 2026-12-19 |
| Backend, full suite (`mvnw clean test`), Task 4 subtask 3 | 296 tests, 0 failures, 0 skipped, 4 min 36 s | 2026-12-19, local, commit 19fefe3, JDK 21, PostgreSQL 18 in Testcontainers |
| Argon2id benchmark (Task 4 subtask 3, laptop, 2 sets plus a 512 MiB heap set) | Warm hash p50 / p95: 1 concurrent 47 to 52 / 64 to 73 ms; 2: 60 to 62 / 88 to 106 ms; 4: 103 to 120 / 152 to 196 ms; 8: 199 to 212 / 281 to 291 ms. Throughput 28 to 35 per second above 2 concurrent. 19.8 MiB per running hash; 0 connections held; unrelated GET p95 up to 19 ms at 2, 87 ms at 8. Chosen N=2, M=4, W=2 s ([password-hashing.md](engineering/password-hashing.md)) | 2026-12-19, local, i5-1035G1 about 2.2 to 2.5 GHz effective |
| Backend, full suite (`mvnw clean test`), Task 4 subtask 2 | 263 tests, 0 failures, 0 skipped, 4 min 23 s | 2026-12-19, local, commit 660f385, JDK 21, PostgreSQL 18 in Testcontainers |
| Identity queries at 100,000 accounts and 122,000 events (Task 4 subtask 2, `EXPLAIN ANALYZE`) | Account by email 0.43 ms cold, 0.11 ms warm; by id 0.06 ms; event retention select 3.4 ms cold, 1.2 to 1.5 ms warm; network-key select 7.1 ms cold, 1.5 to 3.1 ms warm; all on their indexes. Full key-clearing batch of 5,000 rows about 75 ms | 2026-12-19, local compose PostgreSQL 18, scratch database (dropped) |
| Backend, full suite (`mvnw clean package`), Task 4 subtask 1 | 236 tests, 0 failures, 0 skipped, 4 min 46 s | 2026-12-19, local, commit 491ff59, JDK 21, PostgreSQL 18 in Testcontainers |
| Security layer cost (Task 4 subtask 1, 3 runs before and after) | k6 `/api/v1/features` median +0.4 ms, p95 not worse; cold start median 10.3 to 11.0 s (ranges overlap); idle memory unchanged; Lighthouse mobile LCP 0.77 s, no console errors | 2026-12-19, local laptop |
| Backend, full suite (`mvnw clean test`), Task 3 | 201 tests, 0 failures, 0 skipped, 3 min 22 s | 2026-12-19, local, JDK 21, PostgreSQL 18 in Testcontainers |
| Frontend: `npm ci`, lint, test, build, `check:bundle`, `check:deps` | all exit 0; 8 tests | 2026-12-18, local (no frontend change since) |
| Mailpit end to end (real SMTP) | 4 tests pass | 2026-12-19, local |
| Concurrency (10, 25, 50 simultaneous requests), idempotency conflict, real process kill, migration pinning | all pass; 0 deadlocks; address and requester limits exact | 2026-12-19, local |
| GitHub Actions on 6571a4f (Task 3 push) | CI, dependency scan (SBOM and OSV) and Performance all succeeded | 2026-12-18 |
| GitHub Actions on 7347be6 (Task 3 review fix and tests) | CI (backend 122 s, frontend 23 s), dependency scan and Performance all succeeded. Later commits are documentation only and were not run through CI | 2026-12-19 |
| GitHub Actions on 6fd7ac0 (Task 4 subtask 1, implementation 491ff59) | CI (50414094238), dependency scan (50414094394) and Performance (50414094151) all succeeded | 2026-12-19 |
| GitHub Actions on 8eb9f93 (Task 4 subtask 2, implementation 660f385) | CI (50418311390), dependency scan (50418311564) and Performance (50418311386) all succeeded | 2026-12-19 |
| GitHub Actions on 405f6a8 (Task 4 subtask 3, implementation 19fefe3) | CI (50426007701, backend on Java 21 with PostgreSQL in Testcontainers, frontend) and Performance (50426007755) succeeded. Dependency scan (50426008044): INFRASTRUCTURE failure, Maven Central HTTP 429 in "Generate CycloneDX SBOM"; the scanner did not execute, so the scan was incomplete (not an application failure, not a finding) | 2026-12-19 |
| GitHub Actions on 95affaf (documentation push after subtask 3; tree = implementation 19fefe3 plus docs only) | Dependency scan (50426920188) completed successfully: no known findings reported by the completed dependency scan at the time of execution. CI (50426919989) succeeded | 2026-12-19 |
| Not run | Real email provider, two application instances, database kill, any hosting provider, real phone, field metrics | |
