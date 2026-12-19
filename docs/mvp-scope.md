# MVP scope

Decisions behind this scope are in [decision-log.md](decision-log.md). Estimates are in [roadmap.md](roadmap.md).

## Creator pilot (Stages 1 to 3, AI optional)

Sign-up with email verification, creator profile, project drafts and publishing with stage-based evidence, publication slots and archive, media upload, search and filters, public pages with SEO metadata, reports and moderation tools, suggestions and project updates, confirmed contributors, ratings, derived reputation (badge hidden), notifications, account deletion and recovery, onboarding checklist, admin settings, analytics events.

Rules fixed by founder decisions (2026-12-18):
- **Ratings (DEC-018):** email-verified registered users rate. The owner and confirmed contributors of a project cannot rate it. They may rate other projects. One active, updatable rating per account per project. Suspicious patterns go to human review, never automatic permanent punishment.
- **Identity, reputation, ownership (DEC-021):** three separate concepts. Email verification is called email verification. Reputation is derived from eligible ratings, badge hidden in the pilot. Ownership and contribution evidence is separate from both. No identity-document collection without a privacy and security review.
- **Moderation (DEC-020):** the founder is the primary moderator. Role-based, least privilege, audited, with appeals. 48-hour ordinary-report target subject to capacity.
- **Independence (DEC-017):** BuildLoft is an independent brand. Production domain undecided; every domain-dependent setting is configuration.

## Business release (after pilot criteria are met)

Business profile on the same account, requirements (free beta, 30-day expiry), applications, consent-based connections and blocking, tag-based matching with visible reasons, then payments in test mode and live after approval.

Monetization (DEC-019). **Free for businesses:** browsing public projects, discovering creators, searching existing technical solutions, requesting connections, and exchanging contact information after mutual consent. **Paid, later and by stage:** publishing business requirements, for a nominal fee. Fee amount, duration, refunds, renewals and payment provider are undecided. **Never:** mandatory contact fees, commissions on independent deals, mandatory creator subscriptions, pay-to-rank, paid reputation or verification badges. Any change needs separate approval. BuildLoft discovers and connects; deals happen independently.

## Explicit exclusions

In-app messaging, team workspaces, embeddings or AI matching, chatbot, source-code hosting, task management, Redis, Kubernetes, microservices, separate search cluster, escrow or delivery guarantees, AI influence on ratings, moderation, reputation or ranking, public badge during the pilot, organizations and multi-member business accounts, user blocking and ownership-transfer implementation (deferred), third-party analytics trackers, identity-document collection and any identity verification method (deferred, DEC-021), a paid contact fee, pay-to-rank and paid badges (rejected, DEC-019).

## Optional AI analyzer

Independently feature-flagged. The pilot must be able to launch without it. See [engineering/security.md](engineering/security.md).

## Pilot validation metrics (provisional targets, measured exactly as defined)

| Metric | Definition | Target |
|---|---|---|
| Activation | Verified creator publishes a complete idea proposal or at least 1 evidence item within 14 days of sign-up. Denominator: creators invited. | At least 30 projects |
| Useful human feedback | Suggestion or review from a non-owner, non-contributor, non-test, non-AI human, marked useful by the owner. Founder samples 20 to check for inflation. | 80% of projects within 7 days of publishing |
| Implemented suggestions | Status `implemented` with a linked update, from a human non-contributor. | At least 10 |
| 30-day retention | Share of activated creators with at least 1 meaningful action (update, reply, feedback given, edit) between day 8 and day 37 after activation. | About 30% |
| Business interest | Written real requirements (problem, functionality, timeline), not verbal interest. | 10 interviews, 5 requirements |
| Accepted connections | Mutually accepted. | 3 |
| Payment willingness | Written confirmation of a stated amount from businesses who posted free requirements; then checkout completions in the payment stage. | Recorded, no target set yet |
| Moderation | Median and p90 time to first human action, share of ordinary reports within 48 h, backlog age, overturned appeals. | Operational objective, not a commitment |
| Follow-up improvement (PROPOSED, needs approval) | Share of projects whose creator posts an update or edit within 14 days after receiving human feedback. AI suggestions excluded. Tracks the core promise: guidance leads to improvement. | No target set |
| Rating-comment bias | Rating form starts vs submits, star distribution, comparison with 1 and 2 star rate. | Reviewed at pilot end |

The pilot observation period must cover the 37-day retention window.

## Pilot to business criteria

Pilot targets met, moderation backlog under control, and at least 5 businesses with real written requirements. If not met, investigate before building the business side.

## Release gates

| Gate | Evidence |
|---|---|
| G0 | Decisions logged, Stage 0 interviews done, reviewers committed |
| G1 | Creator flow end to end, authorization and slot-concurrency tests pass, backup restored once, terms and privacy pages published, approved password blocklist solution in place before public registration opens (DEC-028) |
| G2 | Relevant discovery and 3 accepted connections, consent and blocking work |
| G3 | Fee, refund and expiry policy approved, test-mode payment tests pass, named support owner |
| G4 | Beta load and security review, legal review, backup and rollback rehearsal |
| G5 | Explicit founder go/no-go, funded operational plan |

Release requirement (DEC-028, founder 2026-12-19): public registration does not open until an approved password blocklist solution exists with documented source, usage rights, provenance, coverage, update policy, integrity verification, memory requirements and failure behavior ([password-blocklist.md](engineering/password-blocklist.md)). Until then the generated and context checks apply, and the product does not claim comprehensive breached-password protection.
