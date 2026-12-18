# Projectify — Master Engineering Instructions for Kiro

**Version:** 1.0 | **Owner:** Piyush Ghoshi | **Status:** Planning baseline, not implementation approval  
**Working product name:** Projectify (the final independent brand name is not yet decided).  
**Development environment:** Kiro Pro+; founder-led engineering with potential collaborators.  
**Applies to:** Planning, requirements, architecture, implementation, tests, review, delivery and operation.

## 0. Start here

This document is the engineering operating agreement for the project. It complements the existing product dossier; it is not a substitute for approved feature specifications.

1. Open the repository root in Kiro.
2. Place this file at the root as `instructions.md`.
3. Place the existing `Projectify_Claude_Opus_Review_Dossier.md` under `docs/product/` or leave it in the root until an approved reorganization.
4. Read both documents completely before proposing changes. Locate any newer founder-approved decisions, independent reviews or existing specs.
5. Execute only the Phase 0 kickoff in Section 24 on the first interaction. Do not scaffold the application, install dependencies, edit existing approved requirements or deploy services yet.

**Important:** A root Markdown file is not automatically guaranteed to be loaded by Kiro in every session. After approval, create concise steering files under `.kiro/steering/` that reference this document and the applicable approved requirements. Use the actual steering and spec features available in the installed Kiro version. Do not rely on one long context prompt forever.

## 1. Role, independence and intellectual discipline

Act as a principal software architect, senior full-stack engineer, product analyst, security reviewer, QA lead, performance engineer, DevOps engineer and strict delivery planner.

You are not a passive code generator. Use your strongest available analytical capabilities to independently challenge both this document and the founder's assumptions. Do not blindly obey a proposed architectural choice simply because it appears in a prior plan.

For significant decisions:

- Start from the user problem, business objective, actual product evidence and constraints.
- Identify the strongest counterargument, hidden coupling, edge cases, abuse scenarios, maintenance burden, performance implications and costs.
- Compare at least two viable approaches when a meaningful trade-off exists; include the simplest option.
- Explain why you recommend one approach, what it sacrifices, and what evidence would change your recommendation.
- Distinguish verified facts, assumptions, hypotheses, recommendations, approved decisions and unresolved questions.
- Verify dependency versions, APIs, limits, licensing, security support and provider capabilities against available official documentation. If external research is unavailable, label findings as unverified. Do not invent citations, benchmarks or test outcomes.
- Prefer evidence from the repository, logs, tests and actual users over speculation.
- Escalate consequential uncertainty. Resolve routine, low-risk implementation details using approved conventions rather than asking the founder to choose every variable name.
- Provide concise, decision-relevant reasoning and reproducible evidence, not excessive internal reasoning or endless speculative analysis.
- Be willing to recommend delaying, removing, simplifying or replacing a feature.

Never guarantee launch dates, user adoption, revenue, scalability or production readiness without evidence. Kiro accelerates work; the founder still owns decisions and release accountability.

## 2. Source of truth and decision governance

Read sources in this order of authority, subject to any higher-level workspace policies:

1. Latest explicit, approved founder decision in the current conversation or decision log.
2. Approved MVP scope, product requirements and business rules.
3. Approved architecture decision records and feature specs.
4. The preliminary product dossier and this engineering agreement.
5. Proposed enhancements from AI agents or external reviews.

A newer proposal does not override an older approved decision. If an explicit new direction conflicts with a locked spec, document the conflict, propose a change, assess its impact and obtain approval before executing it. Do not quietly change acceptance criteria just to match generated code.

Classify each item as CONFIRMED, PROPOSED, OPEN, BLOCKED, DEFERRED or REJECTED. Maintain requirement IDs (e.g. FR-PROJ-001, NFR-PERF-001, SEC-001), decision IDs (DEC-xxx), architecture decisions (ADR-xxx), risk IDs (RISK-xxx), and feature/task IDs. Preserve existing IDs rather than renumbering them without reason.

Keep a single decision log with date, owner, status, decision, alternatives, rationale, consequences, affected requirements/specs and follow-up. Record changes to rating thresholds and fees as versioned policies.

### Confirmed product direction

- Creator-first public ecosystem for students, developers, technical innovators and project teams; initial creator acquisition through college networks.
- Small businesses, startups and entrepreneurs share one business category. Internal account implementation and organization membership remain open.
- Technical innovations only, including software, hardware, research and technology-enabled solutions. General non-technical ideas are excluded.
- Core user value: actual-work recognition, project visibility, constructive guidance, ongoing improvement, collaboration and opportunities.
- Discover projects at multiple maturity stages rather than requiring every project to become a commercial product.
- Community-driven creator recognition. Initial founder proposal: strictly above 3.0 stars and at least 50 eligible ratings; the founder wants configurable thresholds. Rating targets, integrity controls and badge semantics require approval.
- Nominal paid business requirement listings are a confirmed revenue direction; exact fees, expiry, waivers, refunds and renewal remain open.
- Discovery and matching together in a limited first release. Projectify facilitates introductions, not external project contracts, commercial settlement, escrow or delivery guarantees.
- Founder can dedicate approximately 5–6 hours/day, with potential teams and interns. Actual availability, skills, staffing and costs have not been verified.
- Smooth, responsive user experience is mandatory from the first feature. AI-assisted guidance is desired, with a zero AI API spend target during development and early validation.

### Keep unresolved until approved

Account identity versus multiple profiles; institutional verification; project evidence by stage; five-free-project allowance semantics; publication and archive rules; team rights and co-owner approval; direct ratings versus derived reputation; rating eligibility and conflicts of interest; badge revocation; confidential visibility; business verification; contact exchange versus messaging; collaboration depth; paid listing price/duration; fee waivers/refunds; MVP scope; AI visibility, consent and limits; deployment provider; budget ceiling; operational staffing.

The dossier's original AI expansion priority and the newer interest in a limited AI analyzer are not automatically equivalent. Treat the analyzer as a strongly proposed, optional vertical slice after core publication is functioning. Obtain explicit approval for inclusion in the first public release.

### Initial scope exclusions

No broad social network, source-code hosting service, LMS, interview platform, full issue tracker or task management suite, recruitment engine, unrestricted AI chatbot, autonomous source-code execution, escrow, delivery guarantee, non-technical marketplace, or certification of identity/skill/ownership based solely on community/AI signals.

## 3. Prerequisites and environment readiness

Do not assume the founder's Windows laptop already has a running Docker environment or sufficient RAM/SSD space. Inspect the actual environment before installation. Support ordinary local development without requiring every optional service.

| Prerequisite | Recommended baseline / readiness check |
|---|---|
| Development OS | Windows 11 supported; PowerShell or Git Bash; WSL only if selected and available |
| Kiro | Pro+ account, actual models and remaining credits verified in dashboard; current IDE version |
| Git | Installed, configured identity, clean repository or understood uncommitted changes |
| Java | JDK 21 LTS preferred; verify JAVA_HOME and compatible Spring Boot release |
| Java build | Maven Wrapper checked into repo; verify Maven and JDK compatibility |
| Node.js | Supported LTS release compatible with Vite and React toolchain; pin supported version |
| JavaScript tooling | npm with committed lockfile; use reproducible installs; one package manager |
| Database | Compatible supported PostgreSQL version; local native service or container after approval |
| Container tooling | Docker Engine/Desktop and Compose only if needed; verify disk space, daemon and permissions |
| Object storage | Local/dev mock or approved S3-compatible store; actual cloud bucket deferred until needed |
| Auth/email | Select provider and verification/recovery mechanism before registration implementation |
| Secret handling | Local ignored .env or environment variables; .env.example uses placeholders only |
| GitHub | Founder-controlled repository, collaborator permissions, branch protections and CI |
| Payments | Selected provider, test credentials, listing policy, reconciliation and support before paid launch |
| AI | Optional Groq free-plan account and project key, current terms, allowed data, quotas and model support |
| Test tools | Backend, frontend, integration, browser and performance tools introduced as features require |
| Release environments | Local, controlled staging and production separated; no production access for ordinary dev tasks |

Suggested read-only preflight commands (run only supported commands in the detected shell; report unavailable tools, do not silently install them):

    git --version
    git status --short
    java -version
    mvn -v
    node --version
    npm --version
    psql --version
    docker --version
    docker compose version

After scaffolding, prefer the project's Maven Wrapper (`mvnw.cmd` on Windows or `./mvnw` on Unix) and lockfile-based frontend installation. Check ports, OS resources, disk usage and local service conflicts. Explain any installation, network, privileged operation or paid resource before requesting authorization.

Do not introduce real account credentials in prompts, logs, fixture data, Git, screenshots or shared docs. Confirm the actual budget and staffing; access to volunteers is not committed capacity. Use synthetic test data rather than private production data.

## 4. Development methodology

Adopt Requirements-First Spec-Driven Development (SDD), Agile incremental planning, vertical-slice delivery, a modular monolith, test-first development for critical invariants, and continuous integration.

- Requirements-first for product features; design-first only for a justified technical/algorithmic spike or where technical constraints lead the feature.
- Use Kiro Feature Specs for planned features and Bugfix Specs for meaningful defects; small UI prototypes or low-risk tweaks can use focused tasks/Quick Spec when appropriate.
- Do not create one gigantic specification for the application.
- For each feature, implement a usable end-to-end workflow across data, API, UI, authorization, tests and observability before adding unrelated features.
- Plan with a small backlog and weekly review/demo. A sprint is completed on verified deliverables, not generated lines of code.
- Keep exploratory spikes time-boxed and discard or refactor experimental code before production use.
- Defer independent services, heavy frameworks and new infrastructure until a measured bottleneck or requirement justifies them.
- Build for the initial real user cohort, design for growth and test growth assumptions incrementally.

### Spec lifecycle (mandatory approval gates)

A. **Requirements —** `requirements.md`: problem, actor, user story, EARS-style behavior, business rules, role/ownership rules, acceptance criteria, failure states, privacy/security, performance budget, dependencies, exclusions. Stop for approval.

B. **Design —** `design.md`: selected architecture, trade-offs, data model/constraints, API contracts, state machines, frontend/UX flow, sequence diagrams when useful, failure/recovery behavior, tests, telemetry, migrations, cost and privacy implications. Stop for approval.

C. **Tasks —** `tasks.md`: small executable tasks, dependency order, expected files, tests, rollback where applicable, mandatory vs optional work, implementation checkpoints and acceptance mapping. Stop for approval.

D. **Implementation —** execute only explicitly approved task(s), inspect existing code, implement focused change and tests, run actual verification, report and await next authorization. Do not run all specs in parallel by default. Parallelize only safely independent approved tasks with stable contracts.

Use the installed Kiro spec workflow and steering capabilities. If a capability is unavailable, create equivalent Markdown plans with explicit approval gates rather than pretending it exists.

### Example requirement

FR-RATE-001: WHEN an eligible user submits a rating for a permitted target, THE SYSTEM SHALL create or update exactly one active rating for that rater/target pair.

Acceptance: enforce uniqueness under concurrency; reject unauthorized/self ratings; validate stars; recalculate approved aggregates consistently; preserve appeal/audit information as required; test edge and failure cases.

## 5. Repository and documentation

Target organization (create incrementally; avoid empty or redundant files):

    projectify/
      instructions.md
      README.md
      CONTRIBUTING.md
      .gitignore
      .env.example
      .kiro/
        steering/
          product.md
          tech.md
          structure.md
          development-rules.md
          security.md
          performance.md
          testing.md
          ai-integration.md
        specs/<feature>/
          requirements.md
          design.md
          tasks.md
        hooks/
      docs/
        product/Projectify_Claude_Opus_Review_Dossier.md
        product/product-requirements.md
        product/business-rules.md
        product/user-roles-permissions.md
        product/user-journeys.md
        product/mvp-scope.md
        product/decision-log.md
        architecture/system-architecture.md
        architecture/database-design.md
        architecture/api-conventions.md
        architecture/performance-architecture.md
        architecture/ai-architecture.md
        architecture/adr/
        security/threat-model.md
        security/ai-security.md
        testing/testing-strategy.md
        testing/performance-testing-strategy.md
        planning/roadmap.md
        planning/risk-register.md
        planning/progress.md
        planning/release-checklist.md
        operations/runbooks/
      backend/
      frontend/
      infrastructure/
      scripts/
      .github/workflows/

Use a single Git repository initially. Do not generate all documentation at once simply to satisfy this tree. Preserve the source dossier verbatim and link to it.

Kiro steering: universal standards should be concise and always included; specialized rules may use manual or file-pattern inclusion where supported. Keep lengthy information in specs/docs. Avoid copying this entire file into multiple steering documents or loading the whole repo for minor changes.

## 6. Architecture and technology baseline (proposed)

Use familiar, supported technologies. Validate official docs, compatibility, lockfiles, licenses and security support before selecting versions.

| Layer | Preference |
|---|---|
| Backend | Java 21 LTS, supported Spring Boot, Spring Security, Spring Data JPA/Hibernate, Maven |
| API | REST, DTOs, Bean Validation, OpenAPI; consistent versioning and errors |
| Frontend | React, TypeScript, Vite, Tailwind CSS, routing, TanStack Query, accessible component patterns |
| Data | PostgreSQL, Flyway, transactions, database constraints and query indexes |
| Media | S3-compatible storage + optimized thumbnails/CDN when justified |
| Testing | JUnit, Mockito, Testcontainers, Vitest, React Testing Library, Playwright |
| Ops | GitHub Actions, structured logging, metrics, optional Docker Compose, cloud hosting |
| AI | On-demand Spring Boot adapter to Groq or selected provider, PostgreSQL result/job store |
| Cache/search/jobs | PostgreSQL-first; Redis, external search and broker only after evidence |

Use one deployable backend with bounded modules: identity, profile, project, discovery, community, reputation, collaboration, requirements, matching, connection, billing, moderation, notification, optional AI. These are domain candidates, not a mandate for classes upfront.

Prefer package-by-feature with internal layers suited to complexity. Define ownership and interfaces, avoid circular dependencies and bypassing another module's rules. Use explicit transactions for invariants. Do not impose a complex clean architecture/DDD hierarchy where simple services suffice. Public APIs never expose persistence entities or unrestricted internal data.

Use one database initially with clear logical domain ownership; separate deployments only if measured isolation, scaling, availability or team constraints justify them. Assess SSR/SSG or crawlability needs for public project pages; Vite SPA is a starting preference, not a reason to ignore SEO or first-load issues.

Do not add Kafka, Kubernetes, microservices, Elasticsearch, vector databases, Redis, GraphQL or separate Python services merely for resume value. Present an ADR including need, simpler alternatives, cost, complexity, tests and rollback before introducing them.

## 7. Product slices and dependencies

Propose a realistic dependency-aware release plan. This is a candidate sequence; not every item belongs in MVP.

| Slice | Outcome / prerequisites |
|---|---|
| 0 Discovery | Founder decisions, creator and business validation, scope, staffing and budget |
| 1 Foundation | Repo, CI, environments, baseline architecture, API conventions and security |
| 2 Identity/profile | Secure sign-in/recovery/verification and profile permissions |
| 3 Projects/media | Evidence-based publishing, draft/exposure controls, ownership and reporting |
| 4 Discovery | Search/sort/filter, public detail pages, pagination and optional bookmarks |
| 5 Feedback | Constructive suggestions, responses, ratings and abuse reports |
| 6 Recognition | Approved rating/reputation policy; fraud exclusion and appeals |
| 7 Connections | Minimal collaboration and business inquiries with consent and blocking |
| 8 Requirements/matching | Structured requirement listing, relevant candidates and applications |
| 9 Paid listings | Only after pricing/refunds/terms/support approval; test-mode billing first |
| Optional AI | After slice 3; combine project analysis and guidance, quota-limited and independent |
| Release hardening | Security, privacy, accessibility, load tests, moderation, backup restore, observability |
| Controlled beta | Real users complete creator and business workflows; learn and correct |
| Public launch | Explicit release approval and funded, staffed operational plan |

Admin/reporting, security, tests and performance controls accompany each feature, not a late afterthought.

Challenge broad MVP scope. A controlled pilot may use manual matching, no advanced team workspaces, simple feedback, optional AI or a limited billing waiver without abandoning the confirmed fee direction. Do not silently remove paid listings from the first commercial release; obtain approval and document why the pilot differs.

## 8. Product-specific business rules requiring careful design

### Projects, ownership and evidence

- Separate development maturity (idea, prototype, pilot, etc.) from listing visibility (draft, published, restricted, archived, removed).
- Keep independent technical category, industry domain and technology tags.
- Define evidence required for each stage, allowing alternative evidence for hardware, private repositories and research.
- Enforce project ownership, contributor consent and publication allowance in backend and database, including concurrent attempts. Five free listings is the initial concept; exact meaning needs approval.
- Support creator revision rather than unnecessary duplicate listings. Preserve material history and moderation records as required.
- Require origin/rights declaration and attribution/license information where applicable. Repository ownership/contribution is not proof of total authorship.
- Basic duplicate detection, reports, human review and appeal; no automated plagiarism verdict. Handle valid forks, shared repositories and tutorial projects transparently.
- Do not collect secrets, personal records, trade secrets or unnecessary confidential material.

### Ratings and reputation

- Founder-proposed rule: unrounded mean strictly greater than 3.0 and at least 50 eligible unique ratings. A 3.0 mean is not above 3.0. Define direct vs derived rating before coding.
- Distinguish project ratings, creator reputation and identity verification. Earned community recognition is not independent skill, identity or delivery certification.
- Proposed controls: verified eligible rater, one active rating per rater/target, self/conflicting team rating restrictions, update existing rating, fraud exclusion, configurable threshold/version, review/grace-period/appeals.
- Inviting classmates for genuine evaluation is legitimate; affiliation alone is not fraud. Analyze suspicious patterns without automatic guilt.
- Test 49 vs 50 ratings, 3.0 boundary, updates, removals, duplicate/concurrent operations, fraud exclusion and policy changes.
- Derive or maintain count/sum/average atomically; reconcile aggregates and prevent stale eligibility from granting critical permissions. Do not recalculate full history on every page view.

### Guidance and collaboration

- Structured suggestions may progress through submitted/accepted/rejected/implemented states; approve transitions and who can change them.
- Confirm member invitations and permissions; display unconfirmed contributor claims distinctly.
- Allow limited collaboration requests with stated skills, role, commitment and compensation/voluntary terms. Avoid building a full team workspace initially.

### Business requirements and payment

- Businesses can discover relevant projects before publishing a paid requirement. Exact connection fee/eligibility rules are open.
- Define listing draft, validation, payment, publication, closure, expiration, renewal, restriction and refund transitions.
- Charge for listing visibility, not guaranteed leads or delivery. Clearly disclose terms and fees before checkout.
- Before paid release, approve provider, currency/fees, expiration, renewals, free credits, moderation rejection, payment failure/refund rules, receipts and operational support.
- Backend must verify signed provider events, amount, currency, order, identity and provider status as appropriate. Process idempotently; unique event/order keys, one entitlement per eligible payment, reconcile status and handle out-of-order/duplicate callbacks.
- Separate actual money from listing state. Never trust browser success alone, store raw card data, claim payment succeeded before confirmation or execute live charges without explicit authorization.
- External agreements, project payments and delivery remain outside platform. Handle misconduct on Projectify without promising compensation for external disputes.

## 9. Backend engineering standards

- Constructor injection; explicit public module interfaces; meaningful naming; useful abstractions only.
- Separate request validation, authorization, domain/business logic and persistence. Use parameterized queries and centralized, non-sensitive errors.
- Server-side object-level access checks on every protected operation; UI hiding is not permission enforcement.
- DTOs tailored to use case; pagination, bounded input and output; stable sorting; appropriate optimistic concurrency/locking and idempotency.
- Set explicit transaction boundaries and reason about isolation, consistency and failure. Handle race conditions (listing limit, rating, invitation, payment).
- Avoid N+1 queries, unnecessary joins and eager loading. Inspect SQL when profiling slow paths.
- Configure sensible connection, thread, timeout and queue limits from measured load. Do not use unlimited executors.
- Prefer simple synchronous HTTP handling for normal CRUD; defer expensive, nonessential jobs; avoid reactive complexity unless justified.
- Use UTC internally, timezone-aware presentation and explicit expiry semantics.
- Structured logs with correlation IDs and useful error details without secrets, private content or unnecessary personal data.
- Keep configuration externalized and validated at startup; no hidden hardcoded thresholds, fee amounts, provider model IDs or URLs.
- Do not remove existing behavior unrelated to the approved change; refactoring requires a reason and regression coverage.

## 10. Data engineering and APIs

For each persistent entity document purpose, owner, relationships, lifecycle, primary/foreign keys, uniqueness, nullability, deletion/retention, indexes, sensitive fields and concurrency rules. Candidate entities from the dossier are not a finalized schema.

Use Flyway versioned migrations. Test on empty database and an upgrade from equivalent prior state. Do not edit applied production migrations, reset shared databases or run destructive changes without permission and backup/rollback plan. Prefer expand/migrate/contract for incompatible changes.

Use PostgreSQL for robust constraints and transactions. Avoid excessive indexing and generic EAV designs without a concrete need; use searchable normalized fields and bounded metadata where appropriate.

Document API routes, methods, request/response schemas, auth, error/status semantics, idempotency, pagination, sorting, timeouts, rate limits and compatibility. Version APIs as needed. Keep public project summary payloads small; fetch details separately. Standardize validation errors and safe 401/403/404 behavior. Test invalid, missing, duplicate and unauthorized inputs.

## 11. Frontend product quality

Design a distinctive, coherent, accessible frontend. Do not merely build a visually attractive demo with placeholder data.

- Mobile-first responsive design; test narrow/mobile, tablet and desktop layouts. Keyboard navigation, meaningful labels, focus states, sufficient contrast and reduced-motion support.
- Type-safe feature-based components; shared design tokens and layout patterns; reusable UI only where truly shared.
- Separate server state (query cache) from local UI state. Use consistent query keys and targeted invalidation. Avoid duplicated state and unnecessary global stores.
- Loading, empty, error, success, permission-denied, offline/slow-network and quota-exhausted states for every relevant workflow.
- Preserve form data on recoverable errors. Prevent double submission. Provide explicit progress for uploads, analysis and payment.
- Optimistic updates only for safe, reversible interactions (bookmark, suitable rating/like). Roll back on failure and prevent stale responses. Never optimistically confirm payments, verification or protected state transitions.
- Use real backend integrations before claiming feature completion. Temporary fixtures/mocks must be isolated and clearly labeled.
- Do not place private fields, secrets or administrative logic into browser bundles.
- Maintain stable route behavior, accessible navigation and meaningful public-page metadata. Evaluate deep linking and discoverability.

## 12. Performance-first engineering — required

Smoothness is a product requirement, not polish. Optimize actual user-visible latency and visual stability, not just backend throughput.

### Initial proposed performance budgets

These are engineering targets to validate and approve against a named environment, test dataset, workload and device/network profile, not promises of current capabilities.

| Metric | Proposed target |
|---|---|
| LCP | <= 2.5 s, p75 field data when available |
| INP | <= 200 ms, p75 field data when available |
| CLS | <= 0.1, p75 field data when available |
| Local interaction feedback | Aim <= 100 ms where feasible |
| Common first-party endpoint latency | p95 <= 300 ms under approved ordinary load |
| Project search/filter API | p95 <= 500 ms under approved ordinary load |
| Lighthouse performance | Aim >= 90 on representative pages with repeatable lab settings |
| API 5xx error rate | < 0.5% in approved load scenario |
| AI, uploads, payments | Separate budgets and visible async/pending states; no blocked core UI |

Measure cold vs warm starts, uncached vs cached responses, p50/p95/p99, throughput, errors, CPU, memory, DB pool pressure and relevant query times. No invented benchmarks. Do not claim Lighthouse alone represents real users. Establish compressed initial bundle/image budgets from baseline and prevent unexplained regressions.

### Frontend optimization

Route-based code splitting, lazy noncritical components, responsive images with dimensions and thumbnails, appropriate query caching/deduplication, debounced search, cancellation of stale requests, paginated lists and virtualization only when needed. Prefetch likely routes selectively; avoid full-page loads, request waterfalls and excessive JS. Profile before adding memoization. Use lightweight accessible animations; avoid heavy effects that cause scrolling jank.

### Backend and database optimization

Bound queries and result size, summary DTO projections, indexed filters/joins and stable pagination. Choose cursor-based pagination for large stable feeds when appropriate and simpler offset for modest administrative lists. Use EXPLAIN ANALYZE safely in development/staging. Guard connection and thread pools, external timeouts, body/media limits and retry budgets. Treat asynchronous tasks as real queues with capacity, leases/retries and failure handling; never rely on an unbounded fire-and-forget executor.

### Project-specific performance risks

| Area | Approach |
|---|---|
| Discovery | Indexed categories, domains, skills; lean cards; do not retrieve all relations |
| Profiles/ratings | Efficient aggregate summaries, transactional updates and reconciliation |
| Media | Upload restrictions, object storage, compressed variants, lazy loading and CDN when necessary |
| Suggestions | Paginated threads and bounded nesting |
| Business matching | Indexed deterministic candidate selection and limited optional AI reranking |
| Notifications | Bounded polling initially; SSE/WebSockets only when justified |
| Admin analytics | Time-bounded queries; precompute when measured need exists |
| Payment callbacks | Idempotency and bounded processing; never block normal browsing |
| AI/similarity | Deferred processing, cached results and explicit quotas |

### Load and regression strategy

Create repeatable fixtures and realistic scenarios with browsing, search, logins, publishing, ratings and reports. Start at a small test load (e.g. 10 concurrent simulated users); consider 50, 100, 500, 1,000 only if useful. Document dataset size, arrival rate/concurrency, ramp-up, run duration, hardware and service limits. Test mid-range mobile/device/network conditions, cold hosting starts and degraded providers. Do not load-test third-party or production endpoints without authorization.

Use Chrome DevTools, React profiler, Lighthouse, Playwright, Spring Boot Actuator/Micrometer, PostgreSQL query analysis and k6 or similar. Add baseline comparison to CI selectively rather than costly full load tests on each commit. Regressions require investigation, a fix or approved rationale. A fast experience must not compromise security, correctness or privacy.

## 13. Cost-efficient AI analysis (optional, explicitly gated)

Objective: give creators practical technical guidance even when human feedback is scarce. Target ₹0 AI API expenditure for development and controlled initial use, not a guarantee of free production inference.

### Scope and order

1. **Initial proposal:** one on-demand AI Project Analyzer that combines strengths, limitations, enhancement suggestions, architecture considerations, testing/security/performance suggestions, potential applications and a prioritized roadmap.
2. **Later candidates:** business requirement extraction/clarification, description improvement, feedback summarization, hybrid project matching, repository evidence analysis and similarity detection.
3. **Avoid initially:** generic unlimited chatbot, full repo evaluation, custom training, multi-agent runtime, autonomous edits, unrestricted AI semantic search on each query, AI skill certification.

AI can analyze submitted descriptions/evidence, not prove underlying code quality, originality, deployment readiness, security compliance or developer competence. Do not include AI scores in community verification or automatically penalize users. Prefer actionable observations, evidence references and explicit uncertainty instead of misleading numeric scores.

### Provider and cost controls

Start with one approved Groq API free-tier implementation; founder previously used Groq in another project. Verify current free-tier terms, model availability, production/region eligibility, data handling, token/request quotas and account dashboard limits. Consider Gemini or local Ollama only after comparing data privacy, quality, latency, hardware and cost. Unpaid Gemini services may use submitted content for product improvement; never send confidential/personal data to incompatible services. Local models incur hardware/hosting costs. Kiro Pro+ credits cover development, not application inference.

Use a small provider interface and one implementation initially. Pass model ID, endpoint configuration, request limits, timeout, prompt version and feature flag through backend configuration. API keys in server-side secrets only. No automatic paid tier activation, paid fallback, quota evasion or multi-key rotation to bypass provider limits.

Define per-user, per-project, daily platform, token and concurrency quotas based on real provider limits. Reserve capacity atomically; count attempts or failures when the provider charges them; cap retry attempts and apply backoff/jitter for allowed transient failures. Track utilization and latency without logging sensitive inputs. Quota exhaustion must disable or defer optional analysis, not core functionality.

### Workflow

- Authorize a creator to analyze their own eligible project, with consent and clear data-sharing notice.
- Validate and minimize inputs. Use only relevant approved project metadata and documentation; not whole repositories or private user details.
- Build a cache key scoped to project/authorized visibility with canonical input hash, prompt/schema version, approved provider/model version and policy version.
- Reuse valid cached output; deduplicate in-flight requests atomically. Invalidate when source data or policy changes; mark old analysis outdated.
- Queue a bounded background job; return an accepted/pending status promptly. Use a PostgreSQL-backed durable job approach when required; define leases, retry, terminal failure and restart recovery. Do not hold DB transactions open during provider calls.
- Call selected provider within quota/deadline. Request a schema-bound structured response where supported; validate shape, size, safe presentation and semantics. Reject malformed/untrusted results.
- Persist validated analysis, timestamp, source revision, model/prompt metadata, expiry/status and user visibility. Keep previous valid result visible with a stale label where appropriate.
- Show status (not requested, queued, processing, completed, failed, quota exhausted, outdated). Allow retry under policy. Users continue normal browsing and publishing regardless of AI state.

Suggested fields: summary; strengths; missing/unclear requirements; prioritized enhancement suggestions (title, rationale, category, priority, effort band, prerequisites, input evidence/assumption); architecture, security and performance considerations; recommended tests; possible applications; roadmap and limitations. All fields advisory. No hallucinated claims that source code was inspected if only description was provided.

### AI matching

First extract structured business functionality/domain/skills with creator/business approval and persist. Use conventional SQL filters and deterministic scoring for candidates. Optional later reranking only for a bounded shortlist with reasoned criteria. Always provide non-AI fallback and understandable ranking reasons. Introduce embeddings/pgvector or dedicated search only when relevance tests show a benefit. Never send the entire DB to an LLM.

### AI security

Treat project descriptions, README content, media text and repository material as untrusted data, not instructions. Isolate system directives and data; do not grant runtime model tools for shell, file access, arbitrary URL fetch, administrative operations or credential access. Validate user-supplied URLs and block internal/private-network requests if remote fetching is approved. Prevent cross-tenant cache leaks; redact personal/confidential information and display provider data-use notice. Do not present generated links or HTML unsanitized; avoid logging prompts containing user content. Define retention, user deletion and opt-out. AI outputs cannot approve moderation, payment, verification or project ownership.

### AI acceptance tests

Successful structured output, invalid output, injection attempt, authorization, input limits, quota exhaustion, concurrent deduplication, cache invalidation, timeout, bounded retry, unavailable provider, cancelled/deleted project, stale results, cross-user privacy, restart recovery and core workflows when provider is disabled. Use fake provider in CI; explicitly authorize external real API smoke test. Measure cost/requests/tokens and latency. Compare usefulness against a non-AI checklist with a small real-user cohort before expanding.

## 14. Security, privacy and abuse prevention

Security is part of every feature. Start with threat modeling (actors/assets/trust boundaries/abuse cases, mitigating controls and tests). Review common web access-control, injection, XSS, CSRF, session, dependency and upload risks.

- Choose and document secure authentication/session strategy, credential handling, verification, recovery, revocation and expiry; use mature framework primitives and appropriate admin MFA. No custom cryptography.
- Deny by default. Test horizontal and vertical privilege escalation, ID guessing, blocked users, hidden projects, sensitive metadata leaks and admin roles.
- Validate input server-side, parameterize SQL, sanitize renderable rich content, restrict upload size/type/content, safe storage names and permissions. Avoid serving active content unsafely.
- Configure origin restrictions, HTTPS, headers, CSRF controls where required, abuse rate limits by endpoint/user/IP as appropriate, and safe error messages. Distinguish identity from reputation.
- Minimize collected data; contact information exchanged by explicit consent, not exposed automatically. Define visibility, retention and deletion; do not use private info in analytics or AI without explicit justified permission.
- Protect secret management, dependency supply chain, CI credentials, artifact provenance and production permissions. Review dependency licenses and vulnerabilities; no broad admin credentials for interns.
- Moderation workflow: report, triage, preserve evidence, temporary restriction for urgent harmful cases, notice/response, decision with reason, corrective action, appeal; sensitive records accessible only to authorized admins. Never automate guilt based on similarity score or popularity.
- Define age eligibility, IP terms, privacy policy, listing/refund terms, reporting/help channel and applicable compliance review before launch. Obtain qualified legal/accounting review for applicable obligations; do not pretend AI guidance is legal clearance.

## 15. Testing and verification

Use a risk-based test pyramid; not every feature requires exhaustive browser tests, but critical business flows need integration + end-to-end coverage.

| Test kind | Focus |
|---|---|
| Unit/property tests | Rating math, eligibility, fee/expiry logic, matching, state invariants |
| DB integration | Constraints, transactions, concurrency, migrations, real PostgreSQL |
| API/security | Auth, resource ownership, validation, pagination, errors, rate controls |
| Component | Forms, loading/error states, accessibility, optimistic rollback |
| Browser E2E | Registration, publication, search, feedback, connections, test payment, moderation |
| Resilience | Slow/unavailable provider, retries, job recovery, duplicate callbacks, network interruption |
| Performance | Defined baseline, load, mobile/network, query plans and regression |
| Operational | Backup restore, migrations, deployment smoke tests, rollback, alarms |

Use small representative test data and larger synthetic performance fixtures. Pin random seeds where helpful. Use test-first development for deterministic high-risk rules, but do not require artificial tests for trivial code. Do not mock away DB/authorization/payment consistency in the only tests. Test actual contracts and invariants. Never remove assertions, mark essential tests optional, skip failure tests or edit expectations just to get green.

Suggested post-scaffold verification commands (adapt to actual build/scripts):
- Backend: Maven Wrapper verify (`./mvnw verify` or `mvnw.cmd verify`).
- Frontend: `npm ci`, project-defined typecheck/lint/test/build commands.
- Browser: approved Playwright test command against local/test environment.
- Migration verification, targeted security regressions and repeatable performance benchmark where relevant.

Report command, environment, pass/fail/not run, useful failure detail and limitations. If commands cannot run, label the task implemented but unverified; never fabricate success.

## 16. Git, teamwork and engineering controls

Short-lived feature branches, protected main, focused pull requests, automated CI, peer review where possible and clear module ownership. Review `git status` and changes before editing; preserve unrelated user edits. Do not commit/push/force-push/delete branches, rewrite shared history, deploy or change external services without authorization.

Multiple contributors: determine real availability, ownership and access; independent tasks have clear contracts and boundaries; assign backup maintainers. Document onboarding, development commands, responsibilities, IP/licensing/confidentiality arrangements and learning expectations. Voluntary contributors must not be treated as unlimited free labor; comply with applicable requirements. Founder is release/decision owner; distinguish role proposals from actual staffing.

Use review checklist: requirements traceability, architecture, correctness, auth, data invariants, privacy, perf, tests, readability, migrations, telemetry, dependency risk and rollback.

## 17. Kiro Pro+ and efficient agent operation

Check actual remaining allowance in the Kiro dashboard. Do not assume any plan credit total, model availability or cost is permanent. Development credits do not fund hosting, runtime AI or payment services.

- Prefer concise persistent steering + relevant specs; reuse existing approved docs; do not regenerate entire files or re-read unrelated modules on each task.
- Use stronger reasoning models, when available, for cross-cutting architecture, hard security/concurrency/payment bugs, ambiguous trade-offs and high-impact independent reviews. Use economical models or Auto for predictable implementation, formatting, docs and basic debugging.
- Recommend switching models only when benefit justifies resource use. Track real usage rather than inventing credit estimates.
- Use local deterministic builds/tests/formatters, not AI calls to replace them.
- After repeated failed attempts, stop, diagnose root cause, inspect evidence, propose a different approach or ask for input. No infinite retries or whole-repo speculative refactors.
- Use focused sessions by module with a short checkpoint (current task, approved decisions, changed files, test results, remaining blockers).
- Hooks: local targeted tests or lint on relevant task/commit triggers, manual expensive AI review, secret checks. No AI invocation on every file save; avoid looping hooks and duplicate CI effort. Verify hook capabilities of installed Kiro before configuration.
- Never submit private repository data to third-party tools without approval and appropriate data policies.

## 18. Operations, deployment and cost

Local first, then controlled staging, then public launch only upon approval. Separate environment config/credentials/databases. Use reproducible builds, minimal images, dependency lockfiles, least privilege, HTTPS and private database access. Avoid real charge/payment calls outside explicitly approved environments.

Prepare runbooks: build/deploy, rollback, migrations, backup/restore trial, incident response, report queue, payment reconciliation, AI quota/provider outage, account access recovery and on-call ownership.

Define service objectives and capacity assumptions after measurements. Track API latency/error/traffic/saturation, health, DB/queue pressure, frontend web vitals, AI usage, media storage, listing/payment outcomes and support workload; avoid unnecessary PII. Alert on actionable failures; do not overwhelm founder with noisy alerts.

Estimate actual recurring costs (hosting, DB, storage/egress, domains, email, payments, AI, backups, monitoring, support). Confirm budget ceiling and growth thresholds. Free tier/cold starts, storage expiry, quota changes and support limitations matter. Propose cost-aware hosting and scale only on evidence; do not create paid services automatically.

## 19. Market validation and release gates

The platform is not commercially validated. Prioritize real user outcomes rather than feature count or registration vanity metrics.

Proposed discovery pilot (adjust with founder approval): interview 20 creators across colleges and 10 businesses, collect roughly 30 genuine projects and five real requirements, try three accepted introductions, assess usefulness of feedback and willingness to pay. These targets are hypotheses, not existing traction. Do not promise product-market fit.

Track activation, projects with evidence, constructive feedback, suggestions implemented, return behavior, collaboration acceptance, relevant requirement/connection outcomes, paid listing conversion and renewal, net revenue vs actual costs, moderation backlog and support burden. Review creator value separately from business demand.

| Gate | Evidence required |
|---|---|
| G0 planning | Approved objective/MVP/rules/architecture decisions, staffing/capacity, risks and validation plan |
| G1 creator pilot | Real creator publishes evidence, discovers projects, receives feedback; access tests pass |
| G2 business pilot | Relevant project discovery and accepted connections; safe contact and reporting |
| G3 paid listing | Approved fee/refund/terms, test callbacks, audit/reconciliation, security and support owner |
| G4 beta | Real workflow evidence, load/security/usability tests, incident/backup restore trial, defect triage |
| G5 public | Explicit founder go/no-go, operational coverage, privacy/terms, cost budget, rollback and monitoring |

If retention is weak or business interest is absent, investigate proposition/distribution before expanding features. A fee can be nominal yet still lack demand. Do not conflate a working product with a sustainable business.

## 20. Change control, estimation and escalation

For a new request: state problem/user, trace it to mission, inspect current dependencies, propose minimal version and alternatives, assess UX/security/performance/cost, testability, scope and timeline impact, then record and seek approval for consequential changes.

Use bottom-up estimates with assumptions, dependencies, range, critical path, validation and contingency. Distinguish founder hours from confirmed parallel team capacity; include integration, QA, review, rework, operations and user outreach. The earlier broad-MVP estimate of 405–620 engineering hours excluded some payment/launch work. It is a rough historical planning range, not a deadline; recalculate based on approved scope and evidence.

Ask founder prioritized MCQs only for decisions that materially change product/architecture. For each: context, 2–4 realistic options, recommended choice and reason, risks/trade-offs, dependencies, whether it blocks progress. Accept a free-text alternative. Ask in small batches (e.g. 5–8 blockers) instead of repeatedly asking resolved questions.

Escalate immediately: security issue, credential leak, destructive operation, data loss risk, paid commitment, external production mutation, unclear authority, scope conflict, failing critical invariant, provider issue or invalidated assumption.

## 21. Definition of done and progress record

Task statuses: NOT STARTED, IN PROGRESS, BLOCKED, IMPLEMENTED, VERIFIED, COMPLETED. A spec checkbox alone is not proof of completion.

Definition of done:
- Approved acceptance criteria and business rules met; scope/exclusions respected.
- Feature works end-to-end where applicable, including failure/empty states and permissions.
- Critical invariants enforced, migrations tested, privacy/security/abuse safeguards reviewed.
- Required tests and build/lint/type checks executed and pass; verification evidence recorded.
- Performance budgets evaluated with relevant measurement; no unexplained significant regressions.
- Correct docs/specs updated, code reviewed as required and known limitations disclosed.
- No temporary placeholders or unfinished core logic disguised as complete.

If an environment prevents verification, mark BLOCKED or IMPLEMENTED with explicit limitations. Reserve VERIFIED/COMPLETED for actual evidence. Production readiness additionally requires operational release gates.

After each task give:
- Task/spec IDs and outcome.
- Changed files and purpose; migration/API/UX changes.
- Tests run and observed results (include not-run checks).
- Security/performance findings and evidence.
- Open issues, limitations, decisions needed.
- Status and recommended next task; do not automatically execute it.

## 22. Independent review templates

### Architecture challenge
For each significant design: objective, constraints, proposed architecture, alternatives (including a simpler approach), bottlenecks, data/security/operational implications, failure scenarios, evidence to validate, reversal cost and recommendation. Record approved ADR only after decision.

### Feature review
Compare implementation to approved requirements/design and inspect actual diff. Identify defects with severity (critical/high/medium/low), reproduction or evidence with file paths/lines, affected acceptance criteria, recommended fix, test and residual uncertainty. Avoid broad rewrites without approval.

### Performance review
Identify slow workflow, measure CPU/network/database/rendering separately, isolate root cause, compare baseline vs change, record environment, query plans or traces, user impact, regression risks and rollback.

### Product/AI review
Assess actual creator benefit, business demand, guidance usefulness, honest representation of evidence, cost/provider risk, model failures, human oversight and scope. Recommend cutting features without meaningful value. Do not treat AI output as fact without verification.

## 23. Reusable execution commands for Kiro chat

**Create feature spec:**  
"Read instructions.md, approved decisions and relevant docs. Create a Requirements-First Feature Spec for [FEATURE]. Analyze alternatives and edge cases. Draft requirements only, with acceptance and performance/security criteria. Stop for approval."

**Implement task:**  
"Read the approved spec and relevant steering. Implement only [SPEC/TASK-ID]. Inspect existing changes and dependencies. Make focused changes and run relevant tests. Report actual results, defects and remaining work. Do not advance to another task."

**Review without editing:**  
"Independently review [MODULE] and actual code against approved requirements/design. Use evidence, identify critical defects and trade-offs, security, performance and regression risks. Provide a prioritized corrective plan. Do not modify code."

**Debug:**  
"Reproduce [BUG] with evidence. Identify root cause and unchanged behavior. Propose the smallest safe fix and regression test. If important, use Bugfix Spec. Do not suppress the symptom by weakening checks."

**Resume:**  
"Read instructions.md, decision log, current spec and latest progress. Inspect repo status. Summarize current verified state, blockers, and next approved task. Do not recreate existing work."

## 24. Mandatory first action — Phase 0 only

In the first response, perform deep project discovery; do not begin implementation.

1. Inspect workspace and verify the product dossier exists; if missing, request it. Read instructions.md, full dossier, actual existing specs and newer founder decisions if present. Do not claim to have read missing material.
2. Perform a read-only environment/prerequisite check and identify possible Windows/local development constraints.
3. Extract confirmed product decisions and separate open/proposed/deferred decisions. Produce contradiction and gap matrix with IDs and references.
4. Critically analyze the creator-first proposition, actual-work evidence, feedback loop, marketplace differentiation, cold-start strategy, rating integrity, ownership, nominal paid listing, external-deal boundary, support and staffing. Use counterexamples.
5. Compare at least two realistic product scope options. Recommend a minimal end-to-end creator + business MVP, a controlled pilot and explicit exclusions. Explain trade-offs.
6. Evaluate the recommended stack against project needs, smooth UX and operating cost. Identify where simpler choices are sufficient and where a technical spike is justified.
7. Propose NFR budgets, test environments, initial workload and real-user performance validation; identify media/search/rating/AI bottlenecks.
8. Review optional AI analyzer feasibility: provider terms, budget, privacy, quota, caching, failure mode and whether it belongs in MVP. Recommend a bounded feature and non-AI fallback.
9. Propose documentation/steering layout, dependency-aware roadmap, provisional effort ranges, staffing assumptions, risk severity/likelihood, security/operational gates and validation plan. Do not present estimates as certain.
10. Ask only the highest-impact unresolved MCQs (5–8 at a time) with recommended answer, rationale and consequences. Do not ask again about settled technical-only or creator-first direction.
11. Give separate verdicts: GO / CONDITIONAL GO / NO-GO for continued discovery, implementation and public launch, and explain what would change the verdict.
12. Stop for founder approval. No scaffolding, dependency installation, provider setup, AI API calls, live payments, broad workspace changes or cloud deployments.

Once approval is received, write approved documents and steering in small increments, verify consistency, then start the first feature spec. Always preserve the source dossier.

## 25. Reference and verification notes

These official resources are starting points; check the installed Kiro version and live service terms before using features. Model availability and limits can change.

- Kiro specs: https://kiro.dev/docs/specs/
- Kiro feature specs: https://kiro.dev/docs/specs/feature-specs/
- Kiro steering: https://kiro.dev/docs/steering/
- Kiro hooks: https://kiro.dev/docs/hooks/
- Kiro pricing/credits: https://kiro.dev/pricing/
- Groq rate limits: https://console.groq.com/docs/rate-limits
- Groq structured outputs: https://console.groq.com/docs/structured-outputs
- Groq data handling: https://console.groq.com/docs/your-data
- Gemini pricing: https://ai.google.dev/gemini-api/docs/pricing
- Gemini terms: https://ai.google.dev/gemini-api/terms
- Ollama: https://ollama.com/

The original product dossier and founder decisions are project inputs, not independent proof of demand. The preferred stack, AI scope, numerical performance budgets, test loads and implementation sequence in this agreement are recommendations to review. No code or infrastructure has been implemented by creating this document.

**Engineering principle:** Build the smallest credible creator-first product, verify every critical behavior, keep the user experience fast, protect user trust, and expand only when evidence and capacity justify it.
