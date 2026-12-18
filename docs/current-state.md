# Current state

One page. Read this first, then the decision log for detail. Updated at the end of every task. Last updated: 2026-12-19, Task 3 founder-review findings resolved (CI result for the follow-up recorded in progress.md). If this page and the decision log disagree, the decision log wins; fix this page.

## Where we are

| | |
|---|---|
| Stage | Creator pilot, foundations (Tasks 1 to 3 of the roadmap) |
| Active task | **Task 3, email and background jobs: IMPLEMENTED, review findings resolved, awaiting your final approval.** Not COMPLETED until you approve it |
| Last approved and closed task | Task 2c (DEC-022) |
| Next authorized action | Your final approval of Task 3. You also authorized preparing Task 4 **requirements only**, for review ([.kiro/specs/identity/requirements.md](../.kiro/specs/identity/requirements.md)). No Task 4 code, design or tasks until you approve the requirements |
| Production status | Nothing is deployed, no domain exists, no email provider exists, no money has been spent |

## Completed tasks

| Task | What exists |
|---|---|
| 1 | Docs, decision log, steering, preflight |
| 2a | Spring Boot 4 and React skeleton, error contract, feature flags, validated configuration |
| 2b | Flyway, PostgreSQL 18 through Testcontainers, GitHub Actions CI, dependency scanning |
| 2c | Performance harness (Lighthouse CI, k6), bundle and dependency checks, hosting evaluation, local backup and restore rehearsal |
| 3 (awaiting final approval) | PostgreSQL job queue, email layer, Mailpit local testing, 201 backend tests, concurrency and real process-kill tests |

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

## Pending approvals and open questions

| Item | Needed before |
|---|---|
| Review of the Task 3 report and approval to close Task 3 | Starting any further task |
| Task 4 (identity) requirements, design and tasks | Any Task 4 code |
| Final approval of Task 3 after the review follow-up (criterion 15.1 approved with corrections; requester limit now exact; global cap soft by design and documented) | Closing Task 3 |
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

## Latest verified results

| Check | Result | When |
|---|---|---|
| Backend, full suite (`mvnw clean test`) | 201 tests, 0 failures, 0 skipped, 3 min 22 s | 2026-12-19, local, JDK 21, PostgreSQL 18 in Testcontainers |
| Frontend: `npm ci`, lint, test, build, `check:bundle`, `check:deps` | all exit 0; 8 tests | 2026-12-18, local |
| Mailpit end to end (real SMTP) | 4 tests pass | 2026-12-19, local |
| Concurrency (10, 25, 50 simultaneous requests), idempotency conflict, real process kill, migration pinning | all pass; 0 deadlocks; address and requester limits exact | 2026-12-19, local |
| GitHub Actions on 6571a4f (Task 3 push) | CI, dependency scan (SBOM and OSV) and Performance all succeeded | 2026-12-18 |
| Not run | real email provider, two application instances, database kill, any hosting provider, real phone, field metrics | |
