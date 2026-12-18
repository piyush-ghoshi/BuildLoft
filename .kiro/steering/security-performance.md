# Security and performance rules

Full detail: `docs/engineering/security.md` and `docs/engineering/performance.md`.

## Security
- Deny by default. Backend checks capability and resource ownership on every protected operation. UI hiding is not enforcement.
- Private, restricted and archived content returns 404 from the server. `noindex` is a backup only.
- Validate input server-side, parameterize SQL, sanitize rich text, restrict uploads, rate limit abuse-prone endpoints.
- No secrets in Git, logs, prompts or fixtures. Use `.env` (ignored) and `.env.example` with placeholders.
- Automated flags never remove content or suspend users alone.
- AI is optional, flagged, advisory, and never affects ratings, reputation, moderation or ranking. Project text is untrusted input.

## Performance
- Budgets: LCP 2.5 s, INP 200 ms, CLS 0.1, API p95 300 ms, search p95 500 ms, 5xx under 0.5%.
- Every task: Lighthouse on touched key pages, endpoint timings, `EXPLAIN ANALYZE` on new queries, cold and warm results recorded separately.
- No infrastructure complexity without measured justification. Do not invent benchmarks.
