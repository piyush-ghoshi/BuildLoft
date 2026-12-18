# Security and performance rules

Full detail: `docs/engineering/security.md` and `docs/engineering/performance.md`.

## Security
- Deny by default. Backend checks capability and resource ownership on every protected operation. UI hiding is not enforcement.
- Private, restricted and archived content returns 404 from the server. `noindex` is a backup only.
- Validate input server-side, parameterize SQL, sanitize rich text, restrict uploads, rate limit abuse-prone endpoints.
- No secrets in Git, logs, prompts or fixtures. Use `.env` (ignored) and `.env.example` with placeholders.
- Automated flags never remove content or suspend users alone.
- AI is optional, flagged, advisory, and never affects ratings, reputation, moderation or ranking. Project text is untrusted input.
- Email: no real delivery unless explicitly configured; outside production only allow-listed recipient domains; never log addresses, tokens or bodies; remove recipient and token data when a message is finished; no email call inside a database transaction; sends are at-least-once, so design for a harmless duplicate. Throttle per address and message class; never reveal whether an account exists.

## Performance
- Budgets: LCP 2.5 s, INP 200 ms, CLS 0.1, API p95 300 ms, search p95 500 ms, 5xx under 0.5%.
- Every task: Lighthouse on touched key pages, endpoint timings, `EXPLAIN ANALYZE` on new queries, cold and warm results recorded separately.
- No infrastructure complexity without measured justification. Do not invent benchmarks.
- Gates and budgets (`docs/engineering/performance-baseline.md`): `npm run check:bundle`, `check:deps`, Lighthouse CI and k6 run in CI. Never loosen a budget or gate to pass CI; raising one needs a reason recorded in the pull request. Noisy metrics (TBT, slow-network LCP) stay advisory.
- Checkpoints: Task 7 slow-network LCP and public rendering; Task 8 image requirements; Task 9 hosting validation and realistic restore; interaction tests with the first interactive feature; real-user metrics in the pilot.
