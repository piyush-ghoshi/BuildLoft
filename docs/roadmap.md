# Roadmap

Planning ranges, not deadlines. Conservative; not reduced because AI-assisted development is available. Recalculate after Tasks 2 to 4 using real pace.

## Staffing assumption

Solo: 28 engineering hours a week plus about 4 for outreach and support. Contributors are upside only until responsibilities and weekly hours are written down.

## Estimates

| Component | Raw hours | +20% contingency | Weeks at 28 h/week |
|---|---|---|---|
| Core creator pilot, no AI (includes pilot extras) | 340-480 | 408-576 | 14.6-20.6 |
| Optional AI analyzer | 30-45 | 36-54 | 1.3-1.9 |
| Business marketplace (free beta) | 105-148 | 126-178 | 4.5-6.4 |
| Payment integration | 55-80 | 66-96 | 2.4-3.4 |
| Launch preparation (engineering) | 25-35 | 30-42 | 1.1-1.5 |
| **Total engineering** | **555-788** | **666-946** | **23.8-33.8** |

Arithmetic check: sums of the rows are 555 and 788 raw hours. Times 1.2 gives 666 and 946 (rounded). Divided by 28 gives 23.8 and 33.8 weeks.

### Calendar time

| Non-engineering item | Weeks |
|---|---|
| Stage 0 validation (net) | 1-2 |
| Creator pilot observation (about 3 weeks onboarding cohorts, 37-day retention window, analysis) | 8-9 |
| Business validation and free beta | 4-5 |
| Legal, terms, support setup, delays | 2-3 |
| Overlap credit (work done during observation) | -4 |
| **Net added** | **about 11-15** |

Total calendar: 23.8 + 11 = about 35 weeks to 33.8 + 15 = about 49 weeks (8 to 11 months).

### Why this differs from earlier figures

- The earlier baseline was 470-655 raw hours (564-786 with 20% contingency, 20-28 weeks). The founder-approved additions (pilot extras, separated contributor and reputation work, performance work from the first task, hosting spike, email and jobs infrastructure first) add about 85 to 133 raw hours (555-470 and 788-655).
- The earlier "33-42 weeks" figure did not show its arithmetic and did not include those additions. The 20-28 week figure is engineering time only. Adding non-engineering calendar time gives 35-49 weeks.

## Dependency-aware execution order

| # | Task | Depends on |
|---|---|---|
| 1 | Docs, decision log, steering, preflight (this task) | none |
| 2a | Skeleton, API conventions and error contract, central exception handler, feature flags, environment config, design tokens (DEC-013) | 1 |
| 2b | Flyway, PostgreSQL via Testcontainers, GitHub Actions CI, dependency scanning (DEC-013) | 2a |
| 2c | Performance baseline harness (Lighthouse CI, k6 smoke), hosting spike, no purchases (DEC-013) | 2a |
| 3 | Email infrastructure and minimal jobs infrastructure (jobs table, leases, capped retries, bounded worker). COMPLETED (founder approval 2026-12-19, DEC-023): [.kiro/specs/email-and-jobs](../.kiro/specs/email-and-jobs/requirements.md), [engineering/jobs-and-email.md](engineering/jobs-and-email.md) (DEC-016) | 2 |
| 4 | Identity: sign-up, email verification, login, sessions, password reset and change [3-gate]. Gates 1 and 2 conditionally approved and reconciled (DEC-025); Gate 3 plan of 13 tasks, about 160 hours, presented for approval: [.kiro/specs/identity](../.kiro/specs/identity/tasks.md). Minimum password length 15 (D-03). No code, migration or dependency yet | 3 |
| 5 | Capabilities, creator profile, authorization test harness, lean onboarding [3-gate] | 4 |
| 6 | Projects core: drafts, stage evidence, publication slots [3-gate]. Dependency from DEC-025 (D-17): if restricted or unverified accounts may create private drafts, data-loss warnings tied to the 30-day unverified deletion and a draft retention policy are required before release | 5 |
| 7 | SEO experiment on one minimal public project page (pass/fail before the full public frontend) | 6 |
| 8 | Media upload and image optimization | 6 |
| 9 | Discovery and public pages (full SEO if Task 7 passes) | 7, 8 |
| 10 | Reports, audit trail, admin and moderation foundation | 5 |
| 11 | Publication checks and originality flags | 6, 10 |
| 12 | Suggestions and project updates | 6 |
| 13 | Contributor membership: invite, consent, leave, remove, intervals | 6 |
| 14 | Ratings and aggregates [3-gate] | 13 |
| 15 | Reputation snapshots, versioned policies, admin policy config, recompute job [3-gate] | 14, 3 |
| 16 | Notification toggle, first-party analytics events, account deletion and recovery | 3, 5 |
| 17 | Pilot hardening: deploy, backup restore, security pass, terms and privacy pages | all pilot tasks |
| 18 | Optional AI analyzer [3-gate], independently flagged | 3, 6, 12 |
| Checkpoint | Pilot observation against [mvp-scope.md](mvp-scope.md) criteria | 17 |
| Business | Profile and requirements; applications, connections, blocking; tag-based matching; payments in test mode [3-gate]; launch hardening and go/no-go | checkpoint |

Performance checks run from Task 2 after every module (see [engineering/performance.md](engineering/performance.md)). Task 18 can run before or after the pilot starts, because the pilot must launch without it.

## Checkpoints carried forward (founder, 2026-12-18)

| Where | What must happen |
|---|---|
| Task 7 | Re-evaluate slow-network LCP (latency-bound, 2.0 s of the 2.5 s budget) and public-page rendering with server-rendered content and inlined critical CSS |
| Task 8 | Write image optimization requirements before building media upload |
| Task 9 | Revisit the hosting validation plan and test backup restore at realistic size |
| First interactive features | Add interaction performance tests; measure INP from field data once real users exist |
| Pilot | Collect real-user performance metrics |
| Always | Backend startup variability stays an unresolved risk (RISK-016); CPU throttling is a hypothesis, not a finding. Performance gates are never weakened to pass CI. |

## Hosting validation checkpoint (deferred, founder 2026-12-18)

The paid trial does not run until representative workloads exist (after Task 8 media and Task 9 discovery) and a separate financial approval is given. Plan, pass criteria and preconditions: [engineering/hosting-validation-plan.md](engineering/hosting-validation-plan.md). Review point: Task 9 completion report.

## Hosting evaluation (Task 2c, no purchases)

Done 2026-12-18: see [engineering/hosting-evaluation.md](engineering/hosting-evaluation.md) and DEC-015. The table below is the original plan; items that need a running server (cold start on the host, restore, maintenance hours) are still open and need a trial.

Candidates: VPS with Docker Compose and Caddy; free-tier platform hosting; cloud free credits. Provider terms and prices change, so all figures below are unverified until checked.

| Criterion | How to measure |
|---|---|
| Cold start | Time to first response after idle, repeated |
| RAM and CPU | Headroom under Spring Boot + PostgreSQL at seeded load |
| Database performance | Query timings on seeded data |
| Storage and bandwidth | Free quota vs expected media size |
| Backup and recovery | One real restore on the candidate |
| Maintenance load | Hours per month for patching and monitoring |
| Latency | Response time from India (browser and `curl`) |
| Real monthly cost | INR including GST, after any free credits end |

## Cost notes (INR per month, unverified estimates)

| Phase | Estimate | Note |
|---|---|---|
| Development | 0 | Local machine, Oracle Always Free for staging. |
| Pilot | 1,000 to 1,500 (proposed, was 0 to 1,000) | One 2 GB Indian-region server, about INR 924 to 1,109 before tax, plus backups. Measured and researched in [engineering/hosting-evaluation.md](engineering/hosting-evaluation.md). Needs your approval before any purchase. |
| Beta and launch | about 2,000 to 5,000 | Larger server, managed or backed-up database, email. |
| One-time legal review | about 10,000 to 30,000 | Rough guess, needed before public launch. |
| Payment gateway | per-transaction fee | Verify with the chosen provider. |

## Open blockers

Development blockers: PostgreSQL not installed (Task 2b uses Testcontainers, so a native install may not be needed); DEC-010 approval before Task 14. Resolved 2026-12-18: JDK 21 installed, Docker daemon running, DEC-011 approved, Task 2 split (DEC-013). System `JAVA_HOME` still points at JDK 25 (set per shell for now).
Public-launch blockers: legal terms, privacy policy, age policy, grievance contact, fee and refund policy, moderation owner, hosting decision.

