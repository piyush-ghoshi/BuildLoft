# Testing and reporting rules

- Risk-based testing. Test-first for deterministic high-risk rules (rating math, eligibility, slot limits, payment idempotency).
- Use a real PostgreSQL (Testcontainers) for constraints, transactions and concurrency. Do not rely only on mocks for authorization or payment consistency.
- API security tests for ownership, validation, duplicates and unauthorized access. Component tests for forms and states. Playwright for critical flows. Fake AI provider in CI.
- Never weaken assertions, skip failing tests or edit expectations just to pass.
- Run actual build, lint and test commands. If they cannot run, mark the task IMPLEMENTED (unverified) and say why. Never claim success without evidence.

## Report after each task
Task and spec IDs with outcome; changed files; tests run with results (including not run); security and performance findings with evidence; open issues and decisions needed; status; recommended next task. Do not start the next task automatically.
