# Decision log

Owner for all entries: Piyush Ghoshi. Date recorded: 2026-12-18. Status values: CONFIRMED, PROPOSED, OPEN, DEFERRED, REJECTED.
Policy values (rating thresholds, fees, limits) live in versioned, audited configuration, not in code.

| ID | Status | Decision | Alternatives considered | Rationale and consequences |
|---|---|---|---|---|
| DEC-001 | CONFIRMED | Staged build: creators first, then businesses, one architecture. Each stage is a tested, usable increment. No marketplace features during the creator pilot, but entities and module boundaries leave room for them. First complete public release supports both sides, subject to validation. | Creator pilot only; full P0 at once | Tests the riskiest assumption (creators return for feedback) before building the marketplace. Stop/continue checkpoint at each stage. |
| DEC-002 | CONFIRMED (experiment) | React + TypeScript SPA with Spring Boot. SEO approach A: Spring Boot injects title, description, canonical URL, Open Graph, JSON-LD and a readable summary for public project and creator routes; XML sitemap from published items; private, restricted and archived pages return 404 from the server (`noindex` is a backup only); one shared public DTO. | Prerender service; Next.js | Keeps existing skills. Pass/fail criteria: crawler HTML equals user-visible content, social previews work, low maintenance cost, judged separately from page speed. On failure, compare prerender service and Next.js before building more. |
| DEC-003 | CONFIRMED | Lightweight spec process. Full requirements, design and tasks gates only for: auth and authorization, ownership and access control, ratings and reputation, payments and entitlements, AI and privacy, major schema or architecture changes. Other features get one combined requirements+design approval. | Full gates for every feature | Less paperwork. Quality, security and performance requirements are unchanged. |
| DEC-004 | CONFIRMED | One account, optional creator and business profiles. Reputations are independent. Admin roles are separate from profiles. Backend checks capability and resource ownership. Design for future organizations; do not build them. | Separate accounts; organizations now | One login and verification. Slightly more complex permission model. |
| DEC-005 | CONFIRMED | Maximum 5 concurrently published projects per creator, admin-configurable. Drafts and archived projects do not count. Republishing needs a free slot. Lowering the limit never unpublishes. Enforced in a transaction with a row lock, with a concurrency test. Separate draft, storage and upload limits. | 5 lifetime; paid extra slots | Paid extra slots are deferred beyond the pilot. |
| DEC-006 | CONFIRMED | Plan on solo capacity: 28 engineering hours a week plus about 4 for outreach and support. Contributors are upside only. Free tiers first. No paid service without approval, with a monthly INR estimate, benefit and limitation. | Plan with volunteers | Conservative. Volunteer capacity is not counted until commitments are written down. |
| DEC-007 | CONFIRMED | Project ratings 1 to 5. Creator reputation derived from them. One active rating per user per project. Comment mandatory for 1 and 2 stars. Badge hidden during the pilot. Thresholds (average strictly above 3.0 and at least 50 unique eligible raters) are versioned, admin-configurable, audited policies. Not identity or skill certification. | Stars only; direct creator ratings | Instrument the rating form (starts vs submits) and star distribution to check whether the comment rule biases ratings upward or suppresses low ratings. |
| DEC-008 | CONFIRMED | Ideas are allowed as structured proposals (title, problem, proposed solution, intended users, expected functionality, implementation approach, limitations, guidance needed). Later stages need at least one evidence item. A public GitHub repository is never mandatory. Origin and ownership declaration required. Duplicate repository URLs and similar listings are flagged for human review, never auto-rejected. Creator-declared and independently checked facts are shown differently. | No ideas; no evidence minimum | Transparency, not proof of originality. |
| DEC-009 | CONFIRMED | Publish immediately after rule-based checks (mandatory fields, link and domain denylist, file types, duplicates, spam heuristics via rate limits and repeated text, prohibited content). Community reports. Human moderation: receive, classify priority and severity, collect evidence, temporary restriction where justified, human review, notify, record decision, corrective action, appeal. Audit trail. 48 hours for ordinary reports is an operational objective, not a commitment. No permanent removal or suspension from automated flags alone. | Pre-approval; auto-hide after N reports | Auto-hide is avoided because groups can use it against rivals. |
| DEC-010 | PROPOSED (provisionally approved algorithm, details need approval) | Reputation rules. See below. | Direct creator ratings | Needs sign-off before the ratings task (Task 14). |
| DEC-011 | CONFIRMED (founder approval 2026-12-18) | Classification of extra engineering items. See below. | Build everything | Keeps the pilot lean. |
| DEC-013 | CONFIRMED (founder approval 2026-12-18) | Task 2 is split into 2a (skeleton, conventions, error contract, feature flags, environment config, design tokens), 2b (Flyway, Testcontainers, CI, dependency scanning) and 2c (performance baseline harness, hosting spike, no purchases). Approved prerequisites: `git init` (no commits), install JDK 21, start Docker Desktop. | Single large Task 2 | Smaller verifiable increments; 2a does not need Docker or PostgreSQL. |
| DEC-012 | CONFIRMED (working name) | Project working name is BuildLoft (previously Projectify). Final brand name remains open until domain, trademark and social-handle checks are done. | Projectreel; Builtloft; Prototra; keep Projectify | DNS check on 2026-12-18: buildloft.com has DNS records (likely taken), buildloft.io had none. projectify.com and projectify.io are taken. Domain registration, trademark search and web search for conflicts are not done. Original files (instructions.md, dossier) keep the old name by design. |

## DEC-010 reputation rules

- **Membership:** the owner is a membership row with a role. A confirmed contributor (owner included) cannot rate that project. Collaboration on other projects does not block rating. Suspicious patterns (reciprocal pairs, bursts, same device or network) are flagged for moderation, not blocked.
- **Calculation:** each unique eligible rater gets one vote, the mean of their ratings across the creator's projects. Unique raters is the count of distinct raters. Creator average is the mean of the votes (unrounded). Total ratings is shown separately. Eligible when average is above 3.0 and unique raters are at least 50 under the current policy version.
- **Attribution:** a contributor is credited with ratings created while a member (`joined_at` to `left_at`). The owner is credited with all. A rating given before someone joined is not credited to them. If a rater later becomes a contributor on a project they rated, that rating is excluded with a reason code and not deleted.
- **Removal and transfer:** removed contributors keep historical attribution. Moderators can revoke it for misconduct. Ownership transfer needs consent from both sides (admin decides on dispute); the former owner becomes a contributor with an ended interval. Transfer is admin-assisted in the pilot.
- **Project status:** ratings on archived projects still count. Ratings on moderation-removed projects are excluded while removed and restored if an appeal succeeds.
- **Fraud:** excluded ratings keep a reason and audit record. The rater is notified. A different moderator handles the appeal (target 7 to 14 days). Affected creators are recomputed. Evidence is retained.
- **Account deletion:** 30-day recovery period, then anonymization. Ratings stay anonymous without their comment, pending legal review.
- **Policy changes:** versioned with an effective date, a recompute job, notice, and a grace period before any badge removal.

**Independent review:** one vote per rater is simple and resists a single user inflating the unique-rater count. Comments on 1 and 2 stars may bias the pilot toward higher ratings, because commenting costs effort. That is measured, not assumed (see mvp-scope.md metrics). The 50-unique-rater creator threshold is unlikely to be reached in the pilot; that is expected, and the badge stays hidden.

## DEC-011 extra items

| Class | Items |
|---|---|
| Pilot (lean) | Design tokens and about 10 shared components; central exception handling and API error contract; config-backed feature flags (no third-party service); account deletion and 30-day recovery; one email on/off toggle (security emails always sent); lean onboarding checklist; database-backed admin settings screen with audit; first-party analytics events table (no third-party tracker); dependency and vulnerability scanning in CI; backup and restore trial; separate environment configuration; short contributor handover docs. |
| Deferred | User blocking (business stage); ownership transfer implementation; granular notification preferences; organizations and multi-member business accounts. |

## Open and deferred items

| Item | Status |
|---|---|
| Listing fee amount, duration, refunds, renewals | OPEN |
| Contact exchange (default: consent-based, no messaging) | OPEN, default proposed |
| Business verification | OPEN |
| Team workspace depth | DEFERRED |
| Institutional verification | DEFERRED |
| Age policy and legal terms (professional review required before launch) | OPEN, launch blocker |
| Hosting provider (decided by a measured spike in Task 2; no purchase without approval) | OPEN |
| Production AI model and quotas (verify provider terms, processing locations, limits, model availability first) | OPEN |
| Additional paid project slots | DEFERRED |
| Brand: handover says the founder proposed making BuildLoft a sub-brand of codeache.in. This conflicts with the earlier request for a name unrelated to codeache, and DEC-012 does not cover it. Also, "I have finalised this name" is stronger than DEC-012's "working name". | OPEN, needs founder decision (affects domain, URL and trademark checks) |
| Rating eligibility: Q11 answer was "every registered user". DEC-007 says "eligible raters" and instructions.md says verified. Open: is a verified email enough, and do restrictions block submitting a rating or only counting it toward reputation? | OPEN |
| Contact fee: handwritten notes mention a paid direct connection. Only the listing fee is confirmed. | OPEN |
| Moderation owner for the 48 h objective and urgent escalation | OPEN, launch blocker |
| Business pilot unlock: handover suggests useful human feedback plus follow-up improvements. mvp-scope.md currently uses pilot targets, moderation under control and 5 written business requirements. | OPEN |
| Source of these items: `BuildLoft-Kiro-Handover.md` (recovered from earlier conversation, many entries marked UNSURE by its author). Supporting evidence only, not a decision record. | NOTE |
