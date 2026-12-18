# Risk register

Severity / likelihood: H high, M medium, L low. Owner is the founder unless stated. Status: OPEN for all at planning stage.

| ID | Risk | Sev / Lik | Mitigation | Blocks |
|---|---|---|---|---|
| RISK-001 | Empty platform and weak creator return | H / H | Committed human reviewers, one college first, optional AI first review, measure 30-day retention | Public launch |
| RISK-002 | Scope creep while solo | H / H | Frozen stage scope, change control, checkpoints, DEC-011 deferrals | Development |
| RISK-003 | Authorization bugs | H / M | Authorization test harness from Task 5, review at each task | Public launch |
| RISK-004 | Rating manipulation, including weaker ring detection after the teammate rule change (DEC-010) | H / M | One active rating per user, one vote per rater, pattern flags, human review, badge hidden in pilot | Badge release |
| RISK-005 | Businesses will not pay | H / M | Free beta, collect written requirements, test willingness before live payments | Paid launch |
| RISK-006 | Legal and privacy gaps, including account deletion and anonymized ratings | H / M | Legal review, privacy policy, grievance contact, retention rules | Public launch |
| RISK-007 | Founder-only moderation workload | M / H | Priority queue, 48 h objective, recruit a backup moderator, measure workload | Public launch |
| RISK-008 | Groq limits or terms change | L / M | Optional, flagged feature, static checklist fallback, verify terms first | None |
| RISK-009 | SEO approach A underdelivers | M / M | Pass/fail experiment in Task 7 before the full public frontend | Task 9 |
| RISK-010 | Hosting cold starts or low RAM | M / M | Measured spike in Task 2, VPS candidate | Pilot deployment |
| RISK-011 | Mandatory comments on low ratings bias ratings upward | M / M | Instrument form starts vs submits and star distribution, review at pilot end | Badge release |
| RISK-012 | Contributor attrition and unpaid labor issues | M / M | Handover docs, code review, written arrangements, no contributors on the critical path | None |
| RISK-013 | Local machine limits (about 2.3 GB free RAM of 11.8 GB when checked) slow development | M / M | Native PostgreSQL or capped Docker memory, close unused apps, measure in Task 2 | Development |
| RISK-014 | Java toolchain mismatch (PATH has JDK 17, `JAVA_HOME` points to Android Studio JDK 25, Maven uses it) | M / H | Install JDK 21, set `JAVA_HOME` with founder approval, pin in the Maven build | Task 2 |
