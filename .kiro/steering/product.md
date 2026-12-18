# BuildLoft product rules

Creator-first platform for technical projects only. External deals stay off-platform. Details: `docs/decision-log.md`, `docs/mvp-scope.md`.

**Start every session by reading `docs/current-state.md`** (approved decisions, completed and active tasks, pending approvals, risks, baselines, next authorized action).

Purpose: help overlooked students and developers gain recognition through demonstrated technical work, get actionable guidance, improve projects and meet businesses. Creator value must exist with no businesses active. Priorities: security and correctness, responsive UX, reliability and recoverability, creator value, maintainability, cost, evidence-driven scalability. Never fabricate results.

## Fixed founder decisions (2026-12-18, see decision log DEC-017 to DEC-022)
- Independent brand; domain bought later; every domain-dependent value is configuration (`docs/engineering/domain-configuration.md`). No domain, DNS or paid service without authorization.
- Ratings: email-verified users; owners and confirmed contributors cannot rate that project; one updatable rating per account per project; suspicious patterns go to human review, never automatic permanent punishment.
- Business discovery and consent-based contact are free. Only publishing business requirements is paid, later. Never contact fees, commissions, creator subscriptions, pay-to-rank or paid badges.
- Founder is primary moderator. RBAC, least privilege, audit log, appeals. No unrestricted admin for interns or collaborators.
- Email verification, identity verification, ownership evidence and reputation are separate concepts. Say "email verified", never just "verified".

## Source of truth, highest first
1. Latest approved founder decision.
2. `docs/decision-log.md`, approved specs and `docs/mvp-scope.md`.
3. Dossier (`docs/product/`) and `instructions.md`.
4. Agent proposals.

A newer proposal never overrides an approved decision. Record conflicts and ask. Status words: CONFIRMED, PROPOSED, OPEN, DEFERRED, REJECTED.

## Process
- Lightweight specs. Full requirements, design and tasks approval only for auth and authorization, ownership and access, ratings and reputation, payments, AI and privacy, major schema or architecture changes. Other features: one combined requirements+design approval.
- Work one approved task at a time. Do not start the next task.
- Do not commit, push, deploy, create cloud resources, install global tools, or activate paid services without explicit approval.
- Challenge decisions when there is a technical reason. Explain trade-offs and a simpler alternative.
- Stay in the current stage's scope (`docs/mvp-scope.md`). No marketplace features in the creator pilot.
