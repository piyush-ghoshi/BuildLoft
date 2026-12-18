# Testing and reporting rules

- Risk-based testing. Test-first for deterministic high-risk rules (rating math, eligibility, slot limits, payment idempotency).
- Use a real PostgreSQL (Testcontainers) for constraints, transactions and concurrency. Do not rely only on mocks for authorization or payment consistency.
- API security tests for ownership, validation, duplicates and unauthorized access. Component tests for forms and states. Playwright for critical flows. Fake AI provider in CI.
- Never weaken assertions, skip failing tests or edit expectations just to pass.
- Keep stable requirement IDs (FR-JOB-001, FR-EMAIL-001, NFR-PERF-001, SEC-EMAIL-001) in specs, and name the test that proves each one (traceability table in the spec). Specs also number requirements for the validator (Requirement N, criterion N.M); keep both. Do not delete IDs or disable validator rules to remove warnings.
- Concurrency, crash and shutdown behavior is tested on real PostgreSQL, not mocks. Performance changes need a before and after measurement.
- Run actual build, lint and test commands. If they cannot run, mark the task IMPLEMENTED (unverified) and say why. Never claim success without evidence.

## Report after each task
Task and spec IDs with outcome; changed files; tests run with results (including not run); security and performance findings with evidence; open issues and decisions needed; status; recommended next task. Do not start the next task automatically.
