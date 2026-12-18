# Risk register

Severity / likelihood: H high, M medium, L low. Owner is the founder unless stated. Status: OPEN for all at planning stage.

| ID | Risk | Sev / Lik | Mitigation | Blocks |
|---|---|---|---|---|
| RISK-001 | Empty platform and weak creator return | H / H | Committed human reviewers, one college first, optional AI first review, measure 30-day retention | Public launch |
| RISK-002 | Scope creep while solo | H / H | Frozen stage scope, change control, checkpoints, DEC-011 deferrals | Development |
| RISK-003 | Authorization bugs | H / M | Authorization test harness from Task 5, review at each task | Public launch |
| RISK-004 | Rating manipulation, including weaker ring detection after the teammate rule change (DEC-010) and the weaker barrier of email-only eligibility (DEC-018): mass account creation, velocity, reciprocal rings, retaliation | H / M | One active rating per user, one vote per rater, pattern flags, human review (never automatic permanent punishment), badge hidden in pilot, detection design in Task 14 | Badge release |
| RISK-005 | Businesses will not pay | H / M | Free beta, collect written requirements, test willingness before live payments | Paid launch |
| RISK-006 | Legal and privacy gaps, including account deletion and anonymized ratings | H / M | Legal review, privacy policy, grievance contact, retention rules | Public launch |
| RISK-007 | Founder-only moderation workload (founder confirmed as primary moderator, DEC-020; no other moderators assumed) | M / H | Priority queue, 48 h objective subject to capacity, appoint trusted moderators with least privilege when needed, measure workload | Public launch |
| RISK-008 | Groq limits or terms change | L / M | Optional, flagged feature, static checklist fallback, verify terms first | None |
| RISK-009 | SEO approach A underdelivers | M / M | Pass/fail experiment in Task 7 before the full public frontend | Task 9 |
| RISK-010 | Hosting cold starts or low RAM | M / M | Evaluation done in Task 2c; real measurement waits for the hosting validation plan (see RISK-018) | Pilot deployment |
| RISK-011 | Mandatory comments on low ratings bias ratings upward | M / M | Instrument form starts vs submits and star distribution, review at pilot end | Badge release |
| RISK-012 | Contributor attrition and unpaid labor issues | M / M | Handover docs, code review, written arrangements, no contributors on the critical path | None |
| RISK-013 | Local machine limits (about 2.3 GB free RAM of 11.8 GB when checked) slow development | M / M | Native PostgreSQL or capped Docker memory, close unused apps, measure in Task 2 | Development |
| RISK-014 | Java toolchain mismatch (PATH has JDK 17, `JAVA_HOME` points to Android Studio JDK 25, Maven uses it) | M / H | Install JDK 21, set `JAVA_HOME` with founder approval, pin in the Maven build | Task 2 |
| RISK-015 | Slow-network LCP is latency-bound: about five dependent round trips (2.0 s at 400 ms RTT, 80% of the 2.5 s budget), so any new request in the first-paint chain raises it by about 0.4 s on that profile | M / H | Server-rendered content and inlined critical CSS (measured 1.69 s), no new blocking requests before first paint, keep the profile as a warning until then, retest on a real host with TLS and HTTP/2 | Task 9 |
| RISK-016 | Backend start time is unexplained on the dev laptop (median 9.5 s, worst 30 s) and unknown on the host; a slow restart lengthens deploy downtime | M / M | Measure on the host in the hosting validation plan (row 1); record CPU clock with every run; no claims about server start time until then | Pilot deployment |
| RISK-017 | Performance gates flap on shared CI runners and teach people to ignore them | M / M | Three identical attempts per push while reliability is assessed, noisy metrics advisory, thresholds never loosened to pass | None |
| RISK-018 | Hosting choice is based on documents, not trials: real CPU, disk, network from college networks and restore time are unmeasured | H / M | Hosting validation plan, deferred trial after Tasks 8 and 9, separate financial approval | Pilot deployment |
| RISK-019 | Backup restore proven only on a 30 KiB local database; production size, off-server copy and encryption are untested | M / M | Local rehearsal done (Test-BackupRestore.ps1); repeat at seed-data scale and on the host; G1 requires one restore | Release gate G1 |
| RISK-020 | Duplicate email in the narrow window between provider acceptance and recording SENT (any at-least-once queue) | M / L | Idempotency key per message, deterministic Message-ID, harmless duplicates for verification and reset, documented | Task 4 |
| RISK-021 | Personal data (address, token, body) retained in tables or leaked in logs | H / M | Null recipient and params at terminal state, retention purge, HMAC for throttling, log-capture test, redacted errors | Task 3 |
| RISK-022 | Accidental real email from a non-production environment | H / L | Provider defaults to none, allow-list outside production, production-only strictness, no credentials in the repository | Task 3 |
| RISK-023 | Own job queue has a concurrency or recovery bug | M / M | Real-PostgreSQL concurrency, crash and shutdown tests; db-scheduler fallback behind the JobQueue interface | Task 3 |
| RISK-024 | Sending domain and DNS (SPF, DKIM, DMARC) not ready; depends on the open brand and domain decision | M / H | Local and Mailpit testing only until decided; decision listed as open | Real delivery |
| RISK-025 | Identity, reputation and ownership evidence get confused in the data model or UI (for example "verified" meaning only email, or a high rating read as proven ownership) | M / M | DEC-021 naming rules, separate columns and labels, review in Tasks 4, 6 and 14 | Task 4 |
| RISK-026 | A domain-dependent value (URL, sender, cookie, CORS, canonical) is hard-coded before the production domain exists | M / M | All such values are configuration (DEC-017); [domain-configuration.md](engineering/domain-configuration.md) names the owner task; startup validation refuses unsafe production values | Production deployment |
