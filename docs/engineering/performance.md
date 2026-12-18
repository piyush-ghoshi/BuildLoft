# Performance

Measured baseline, scripts and CI gates: [performance-baseline.md](performance-baseline.md). Hosting validation plan: [hosting-validation-plan.md](hosting-validation-plan.md). Hosting costs and latency: [hosting-evaluation.md](hosting-evaluation.md).

Performance is an acceptance criterion from Task 2 onward, not a final step. Budgets are provisional until validated against a named environment, dataset, device and network profile. Do not claim numbers that were not measured.

## Budgets

| Metric | Target |
|---|---|
| LCP | 2.5 s or less (p75, field data when available) |
| INP | 200 ms or less (p75, field data when available) |
| CLS | 0.1 or less (p75, field data when available) |
| Lighthouse performance on key pages | 90 or more, repeatable lab settings |
| Common API p95 | 300 ms or less |
| Search and filter API p95 | 500 ms or less |
| API 5xx rate in the approved load scenario | under 0.5% |
| Interaction feedback | about 100 ms where feasible |

Key pages: home or search, project detail, publish form, profile.

## Per-task definition of done

1. Lighthouse on touched key pages, compared with the baseline.
2. Endpoint timings (Actuator and Micrometer) for new endpoints.
3. `EXPLAIN ANALYZE` on new queries against seeded data.
4. Cold and warm results recorded separately, with environment details.
5. Regressions investigated, fixed, or approved with a reason.

## Standing requirements

- Route-based code splitting. TanStack Query caching and request deduplication.
- Debounced search with cancellation of stale requests.
- Optimistic updates only for safe, reversible actions (bookmarks, rating star display), with rollback. Never for suggestion status, moderation, payments or verification.
- Responsive, optimized images with dimensions, lazy loading and thumbnails.
- Pagination and bounded responses. Summary DTOs for lists.
- Accessible loading, empty and error states. Mobile-first layouts. No unnecessary full-page reloads.
- ETag and cache headers for public pages.
- In-process Caffeine cache only after measurement shows a need. No Redis or search cluster without evidence and an ADR.
- Lighthouse CI on 3 to 4 key pages and a short k6 smoke test on our own staging. Full load tests only before beta, starting at 10 users. Never against third parties or production without authorization.
- Do not add infrastructure complexity without measured justification.
