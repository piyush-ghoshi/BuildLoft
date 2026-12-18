INDEPENDENT REVIEW EDITION / 17 DECEMBER 2026

# PROJECTIFY

## Discover innovation. Recognize talent. Build opportunities.

Creator-first technical innovation platform

Product concept, requirements baseline, business model, technical direction and independent review brief.

Prepared for: Claude Opus / independent product and engineering reviewer

Founder: Piyush Ghoshi

Version 1.1 | Preliminary requirements | Not approved for implementation

### Review mandate

Challenge the product rather than endorse it. Distinguish founder decisions from proposed implementations. Identify contradictions, costly assumptions, missing requirements and the smallest credible release.

### Evidence status

Based on the founder’s original Projectify concept and subsequent discussion. No market interviews, traction, staffing commitments, operating costs or willingness-to-pay data have been independently verified. All numerical planning assumptions are illustrative unless explicitly marked as founder-proposed.

## 01. Executive summary & reading guide

Projectify is a public platform for students, developers, technical innovators and project teams to showcase work, receive technical guidance, improve projects, find collaborators and establish community recognition. Businesses can discover relevant technical solutions and publish paid requirements. External commercial deals remain outside the initial platform.

### Central proposition

Discover people through what they build, help them improve what they build, and connect what they build with people who need it. Creator value must exist even in the absence of paying businesses.

### Document map

| Section | Contents |
| --- | --- |
| 02–04 | Problem, product direction, decisions and stakeholders |
| 05–08 | Listings, discovery, guidance, collaboration and reputation |
| 09–11 | Business marketplace, fees, ownership and moderation |
| 12–14 | Architecture, data model, security and operational quality |
| 15–17 | MVP scope, team, delivery and validation |
| 18–20 | Risk register, unresolved decisions and Claude Opus review instructions |

### Status vocabulary

CONFIRMED = explicit founder direction. PROPOSED = recommended implementation, not approved. OPEN = decision still required. DEFERRED = candidate for a later release. A confirmed direction does not imply a validated commercial assumption.

## 02. Problem, mission & differentiation

### Problem statement

Technical work is frequently confined to academic submissions, hackathons, repositories and personal portfolios. Creators may lack exposure, constructive guidance, complementary skills or paths to practical adoption. Businesses may have difficulty discovering existing prototypes and the people who built them.

### Mission

Enable technical creators to gain recognition for actual work, receive useful feedback, improve their projects and access real-world opportunities without making commercial success a prerequisite for participation.

### Product hypotheses

- Creators will return to receive and act on guidance, not merely upload a portfolio once.
- Evidence-linked projects can improve talent discovery beyond self-declared resumes.
- Businesses will find value in adapting relevant existing projects rather than always starting from scratch.
- A nominal listing fee can contribute toward operating costs without undermining creator access.

### Positioning and boundaries

Projectify is not intended to replace GitHub, LinkedIn, a freelance transaction platform or an issue tracker. It connects project discovery, structured improvement and opportunity discovery. Claims that competing platforms have fake profiles are not established evidence and should not be used as marketing facts.

### Technical-only scope

Software, hardware, IoT, embedded systems, robotics, AI/ML, data, cloud, cybersecurity, games, technical research and technology-driven automation may qualify. General non-technical ideas do not. Category, industry domain and technology stack should be separate attributes.

## 03. Founder decision baseline

| ID | Confirmed direction / status |
| --- | --- |
| D01 | Creator-first public innovation ecosystem; long-term ambition includes commercialization. |
| D02 | Students, developers and innovators are the core audience; initial acquisition through multiple colleges. |
| D03 | Businesses and startups share one business category. |
| D04 | Only technical innovations; prior non-technical choice was corrected. |
| D05 | Project visibility, guidance, collaboration and real-work recognition are primary benefits. |
| D06 | Community ratings; initial founder-proposed eligibility: above 3 stars and at least 50 ratings. Exact integrity rules remain open. |
| D07 | Nominal fee for publishing business requirements; purpose is operating-cost sustainability. |
| D08 | Discovery and matching together in a limited first release; external contracts and delivery outside platform. |
| D09 | Founder-led development, with potential teams and interns; later paid recruitment as needed. |
| D10 | Founder reports 5–6 hours/day; budget flexible if justified. No committed team capacity yet established. |

Original concept also includes five free project listings. The meaning of that limit (active versus lifetime, archives and additional charges) is OPEN. Exact pricing, private messaging, account role architecture and publication evidence requirements are also OPEN.

## 04. Stakeholders, access & core journeys

| Actor | Primary actions and access |
| --- | --- |
| Guest (proposed) | Browse public projects and requirements; no rating, posting or contact actions. |
| Creator | Publish work, request guidance, rate, review, respond to suggestions, seek collaborators, apply to requirements. |
| Business | Browse evidence, save projects, publish paid requirements, review applicants, express interest. |
| Moderator | Review reports, suspicious ratings, ownership claims, abusive content and appeals; limited permissions. |
| Administrator | Configure limits/fees, manage roles, audit actions and oversee operations. |
| College partner | Initially offline onboarding and showcases; dedicated dashboard deferred. |

### Creator journey

Register → verify email → build profile → submit project evidence → publish → receive feedback → respond or improve → gain recognition → explore collaboration or business interest.

### Business journey

Register → browse existing solutions → choose direct inquiry or draft requirement → review fee and terms → pay if publishing → receive applications → accept connection → negotiate independently.

### Authorization decisions

One identity with optional creator/business profiles is proposed; separate accounts, organization membership and business approval remain open. All sensitive actions must enforce object-level authorization, not merely UI restrictions.

## 05. Project publication & lifecycle

### FR-01 | Project listing

A listing includes title, summary, problem, solution, category, domain, stack, stage, features, limitations, future enhancements, media, optional repository/demo/documentation links, owner, team, originality declaration, license and collaboration/commercial availability.

### FR-02 | Lifecycle

Idea → concept → under development → working prototype → functional project → pilot-ready → creator-declared production-ready. These are optional maturity labels, not mandatory progression or platform certification. Publishing status is separate: draft, published, restricted, archived, removed.

### FR-03 | Evidence by stage (proposed)

| Stage | Illustrative evidence |
| --- | --- |
| Idea / concept | Structured technical proposal, problem and approach. |
| Under development | Design, screenshots, progress notes or repository. |
| Prototype / functional | Demonstration, implementation evidence, documentation. |
| Pilot / production claim | Testing evidence and known limitations; no platform guarantee. |

### Acceptance conditions

- Only authorized owners/editors can change a project. Required fields and media limits are enforced server-side.
- Private drafts are not searchable; archived/restricted listings are excluded from public results.
- A project can evolve without resetting its identity, ownership or moderation history.
- Publication allowance is enforced atomically; five free listings remain a proposed policy detail.

## 06. Discovery & evidence-of-work profiles

### FR-04 | Search and filtering

Search by title, problem, functionality, domain, category, stack, stage and availability. Provide pagination, clear filters, empty states and bookmarks. Default ranking should favor relevant results, not simply popularity.

### FR-05 | Creator profiles

Display self-declared skills alongside supporting projects, evidence links, confirmed contributions, development history, community ratings and accepted suggestions. Distinguish self-claimed, project-supported and independently checked attributes.

### FR-06 | Matching (proposed)

Start with keyword and structured attribute matching. A transparent relevance score can use domain, skills, required functionality and availability; do not let ratings dominate. Show why a result was matched. Advanced AI or semantic search is deferred until conventional search demonstrably fails.

### Acceptance conditions

- Search returns only accessible, published content.
- Results are paginated and reproducible for a fixed query and dataset.
- A business can identify relevant projects without paying to browse.
- Claims about technical proficiency are attributed to evidence and not represented as certification.

### Differentiation test

Ask reviewers whether evidence-linked project profiles provide sufficient additional value over an organized GitHub portfolio, LinkedIn profile or existing showcase community. The answer is not yet known.

## 07. Community guidance & collaboration

### FR-07 | Community feedback

Registered eligible users may contribute project ratings, written reviews, comments and constructive improvement suggestions. Users may report abuse and block other accounts. Distinguish opinions from validated assessments.

### FR-08 | Structured suggestions

Proposed workflow: submitted → under consideration → accepted/planned → implemented, rejected or closed. Creators can request help in architecture, security, performance, testing, deployment, UI/UX, features or real-world applications. Contributors may be acknowledged for implemented suggestions.

### FR-09 | Collaboration

Creators may describe required roles, skills, goals, commitment and compensation or voluntary terms. Interested contributors submit structured requests. Owners accept or reject; confirmed participants may appear on the project. Full task boards, sprint tracking and code hosting remain out of scope.

### FR-10 | Progress updates

Allow project changelogs, new evidence, implemented suggestions and contributor updates. Advanced version comparison and social feeds are deferred candidates.

### Acceptance conditions

- Suggestion status changes require authorization; contributors cannot falsely mark their own suggestion implemented.
- Team invites require consent before a registered account is shown as a confirmed contributor.
- Creators can decline or close requests and report inappropriate behavior.
- Guidance is community advice, not guaranteed expert review.

## 08. Ratings & earned recognition

CONFIRMED direction: community-driven ratings should motivate students and developers to seek genuine feedback and earn recognition. Initial founder threshold: average strictly above 3.0 and at least 50 ratings. The founder wants to adjust thresholds as experience reveals inconsistencies.

### Proposed calculation

For eligible unique raters, average = sum of valid active star values divided by the number of valid active ratings. Eligible when count ≥ 50 and unrounded average > 3.0, subject to integrity checks. Exactly 3.0 does not satisfy “above 3.” The precise target (direct creator ratings versus derived project ratings) remains OPEN.

| Case | Proposed outcome |
| --- | --- |
| 4.9 / 49 eligible raters | Not yet eligible; count below threshold. |
| 3.0 / 50 | Not eligible under strict above-3 rule. |
| 3.1 / 50 | Numerically eligible; integrity conditions still apply. |
| 4.5 / 60, 15 fraudulent | Recompute using only eligible ratings; may lose badge. |

### Integrity controls

- One active rating per eligible rater per target; edits replace earlier values. No self-rating or team-member rating of own projects.
- Email verification, rate limits, suspicious clustering and reporting; do not penalize genuine classmates merely for belonging to one institution.
- Configurable thresholds, policy versions, audit trail, review/appeal and revocation rules.
- Label earned badge as community recognition, not identity verification or guaranteed competence.

OPEN: direct creator ratings, eligibility evidence, conflict-of-interest treatment, policy transition/grace period and badge wording. Raising thresholds alone does not defeat coordinated manipulation.

## 09. Business marketplace & connections

### FR-11 | Requirement listing

Business requirements include title, industry, problem, desired solution, required functionality, preferred technologies/skills, budget range or negotiable flag, timeline, collaboration type, eligibility, status and expiry. Businesses can browse first before paying to publish.

### FR-12 | Applications and contact

Creators submit relevant project links, brief approach and availability. Businesses evaluate applicants. Both sides may initiate structured connection requests, subject to final rules. Accept, reject, withdraw, block and report operations must be supported.

### FR-13 | Commercial availability

Creators may flag work as showcase-only, open to collaboration, customization, licensing, acquisition discussions or partnership. A flag indicates willingness to discuss, not verified ownership or a binding offer.

### External transaction boundary

Projectify facilitates discovery and introductions only. Negotiation, contracts, licensing, delivery and payment for development occur independently. No escrow, delivery guarantee or commission on external deals is planned initially. Platform misconduct still requires moderation.

### Acceptance conditions

- Requirements only become publicly visible when eligible and publication payment/waiver is confirmed.
- Applications cannot be submitted to closed, expired or restricted requirements.
- Contact information is shared voluntarily and never automatically revealed from account records.
- Rate limits, structured applications and abuse reporting prevent unlimited unsolicited contact.

## 10. Listing revenue & payment lifecycle

CONFIRMED: a nominal business requirement publication fee supports infrastructure, maintenance, moderation and future expansion. Exact amount, duration, refunds and renewals are OPEN. Free creator access is a core product principle.

### Payment lifecycle (proposed)

Draft → content validation → payment pending → server-confirmed payment → published → closed/expired. Failure, cancellation, rejection, refund and duplicate callback states must be explicitly modeled. A listing fee purchases visibility, not guaranteed leads or successful delivery.

### Illustrative unit economics

| Assumption | Example only |
| --- | --- |
| Fee per listing | INR 49 |
| Payment deductions | 3% hypothetical |
| Net per listing | INR 47.53 |
| Monthly operating expense | INR 2,000 |
| Break-even volume | 43 paid listings/month (rounded up) |

Formula: required paid listings = ceiling(monthly cost / net contribution per listing). Include taxes, refunds, storage, moderation, support, marketing and founder compensation where relevant. The example is not an actual provider quote or revenue forecast.

### Payment acceptance conditions

- Backend validates provider signatures, expected amount/currency and order ownership. Idempotent processing prevents duplicate publication.
- Maintain receipt, payment, listing entitlement and refund records. Do not store raw card details.
- Make terms, expiry and refund conditions visible before checkout; reconcile provider records.
- Admin fee changes must not retroactively alter already purchased entitlements.

## 11. Originality, ownership & moderation

### FR-14 | Ownership and evidence

Require ownership/origin declarations: original individual or team work, academic, tutorial-based, open-source contribution, modified open-source or research. AI assistance may be a separate disclosure. Attribution and applicable licensing are required; repository access does not establish authorship.

### FR-15 | Risk-based checks

Start with duplicate repository URL and listing checks, media limits, reporting and human review. Optional repository account integration and similarity analysis are later enhancements. Shared repositories and forks are not automatically evidence of theft.

### FR-16 | Dispute workflow

Receive report → preserve evidence → triage severity → notify relevant parties where appropriate → collect responses → assess → restrict/correct/remove or dismiss → record decision → appeal. Urgent harmful content may require temporary restriction before full review.

### FR-17 | Administration

Manage users, listings, ratings, reports, categories, fees, eligibility rules, restrictions and appeals. Role-scoped moderation tools, reason codes and audit records are mandatory. Payment/refund privileges should be separated from routine moderation where practical.

### Privacy and policy

Do not require public source code for every project. Private repositories, confidential work and hardware prototypes need alternative evidence. Warn users against posting secrets, personal data or restricted IP. Legal obligations, age policy and jurisdiction-specific requirements require qualified review before public launch.

## 12. Preliminary system architecture

PROPOSED: React + TypeScript frontend; Java + Spring Boot modular monolith; PostgreSQL; object storage; external payment provider; optional Redis. Technology versions and hosting vendor remain undecided.

| Layer | Responsibilities |
| --- | --- |
| Web client | Responsive UI, forms, discovery, profiles, dashboards, accessibility. |
| API / identity | Authentication, authorization, validation, rate limiting, error handling. |
| Domain modules | Identity, projects, community, collaboration, reputation, requirements, matching, connections, billing, moderation. |
| Persistence | PostgreSQL transactions, constraints, indexes, migrations. |
| Media | Object storage, controlled upload, size/type validation and delivery. |
| Background jobs | Notifications, expiry, reputation recalculation and reconciliation. |
| Infrastructure | CI/CD, secrets, monitoring, backups, environments and recovery. |

### Engineering principles

- Start with clear module boundaries and one deployable backend; extract services only when measured need justifies it.
- Use database constraints and transactions for critical invariants; design asynchronous tasks for idempotency.
- Keep provider integrations behind interfaces and isolate payment callbacks.
- Avoid Kubernetes, dedicated search clusters, AI matching and distributed infrastructure until needed.

## 13. Conceptual data & API inventory

| Domain | Candidate entities |
| --- | --- |
| Identity | User, CreatorProfile, BusinessProfile, Role, Verification |
| Project | Project, Category, Industry, Technology, Media, Evidence, TeamMembership, Update |
| Community | Rating, Review, Suggestion, SuggestionStatusHistory, Acknowledgment |
| Opportunity | Requirement, Application, ConnectionRequest, CollaborationRequest |
| Billing | PaymentOrder, PaymentEvent, ListingEntitlement, Refund |
| Safety | Report, ModerationCase, Restriction, Appeal, AuditEvent |
| Operations | Notification, Bookmark, PolicyConfiguration |

### Candidate API groups (not final contracts)

/auth, /profiles, /projects, /search, /ratings, /suggestions, /collaborations, /requirements, /applications, /connections, /payments, /reports, /admin, /notifications.

### Key invariants

- Unique active rating per rater/target; no unauthorized rating edits.
- Only accepted invitations become confirmed team memberships.
- Payment event identifiers are unique; a successful order grants at most one entitlement.
- Listing ownership, status and visibility are enforced on every write and read.
- Audit records retain actor, action, time and reason for sensitive transitions.

Schema, endpoints, pagination formats, error codes and transaction boundaries must be defined after business-rule approval. This inventory is deliberately not a database implementation.

## 14. Security & non-functional requirements

| Area | Proposed requirement / acceptance approach |
| --- | --- |
| Authorization | Test horizontal and vertical access violations across every private object and admin action. |
| Authentication | Secure sessions/tokens, email verification, recovery, throttling and admin MFA. |
| Content safety | Sanitize rich text; validate uploads; restrict executable files; protect external link handling. |
| Data privacy | Minimize collection; consent-based contact exchange; retention and deletion procedures. |
| Payment integrity | Signed callbacks, idempotency, reconciliation, least privilege and audit. |
| Performance | Define baseline load and p95 latency targets; measure search and listing operations. |
| Reliability | Backups, restore test, error alerts and expiry/job retry behavior. |
| Accessibility | Keyboard navigation, labels, contrast and responsive layouts. |
| Maintainability | Module boundaries, CI checks, tests, migrations and documented runbooks. |

Concrete performance targets, availability commitments, retention periods and load assumptions are OPEN. A public release requires threat modeling, security review and operational ownership; a working demo alone is not production readiness.

## 15. MVP boundary & release gates

| Priority | Scope |
| --- | --- |
| P0 candidate | Authentication, profiles, project publish/search, basic evidence, ratings, structured suggestions, reports/admin, business requirements, basic matching, connections, listing fee processing and essential notifications. |
| P1 candidate | Advanced collaboration, team confirmation workflows beyond basics, changelogs, contribution acknowledgments, repository integration, analytics, following. |
| P2 / growth | Semantic search, AI recommendations, institutional dashboards, premium plans, mentorship network and advanced similarity detection. |
| Excluded initially | Code hosting, full social network, task management suite, escrow, commercial delivery guarantee, interview platform, non-technical marketplace. |

### Release gates

- G0: Confirm product rules, MVP scope, owners and validation plan.
- G1: Creator workflow works end-to-end; real users publish evidence and receive useful feedback.
- G2: Business workflow works end-to-end; relevant discovery and accepted connections are demonstrated.
- G3: Before paid publication: payment/refund/reconciliation tests, clear terms, support ownership and security review.
- G4: Controlled beta: moderation and backup/restore tested; defects triaged; public launch decision based on evidence.

Reviewer should challenge whether all P0 candidates are necessary. A narrower pilot can test creator value and business matching before a full paid public release without abandoning the founder’s nominal-fee direction.

## 16. Team, delivery & capacity

Founder reports access to teams and interns and intends to hire management specialists and developers later. No headcount, skill assessment, weekly commitments or funding for recruitment has been confirmed. Plan against committed capacity, not interested people.

| Function | Accountable work |
| --- | --- |
| Founder / product | Scope decisions, architecture, prioritization and release approval. |
| Engineering | Frontend/backend implementation, integrations, code review and ownership. |
| QA / design | Acceptance tests, usability, accessibility and regression verification. |
| Community / trust | Reports, moderation, creator onboarding and support. |
| Growth | College partnerships, direct business outreach and validation. |
| Operations | Hosting, monitoring, backup, security incidents and payment reconciliation. |

### Illustrative engineering estimate

Earlier module estimates total 405–620 productive hours for a broad MVP, excluding sustained outreach and advanced integrations; paid listing integration was not explicitly budgeted in that estimate and requires separate estimation. At 30–36 hours/week, 405–620 hours implies roughly 12–21 weeks before additional payment and launch work. This is a rough planning range, not a deadline.

### Contributor safeguards

Define voluntary and fair arrangements, learning outcomes, IP/licensing, access control, code review, backup maintainers and handover documentation. Review applicable requirements before engaging unpaid interns. Do not distribute production secrets or rely indefinitely on unpaid operational labor.

## 17. Validation & success measurement

### Creator validation

Interview 20 creators across multiple colleges; collect 30 genuine projects; observe whether creators receive useful suggestions and return to implement them. These numbers are proposed pilot targets, not evidence of demand.

### Business validation

Interview 10 businesses, collect five genuine technical requirements and attempt three mutually accepted introductions. Test willingness to pay the proposed nominal fee, rather than assuming that inexpensive listings will convert.

| Metric | Definition / purpose |
| --- | --- |
| Activation | Eligible new creators who publish a project with evidence. |
| Useful feedback | Projects receiving at least one substantive suggestion, assessed with a defined rubric. |
| Retention | Activated creators returning within a defined 30-day window. |
| Improvement | Accepted suggestions marked implemented with supporting update. |
| Match outcome | Mutually accepted connections / eligible requests. |
| Paid conversion | Businesses purchasing listing / eligible businesses shown the offer. |
| Sustainability | Net revenue / actual operating expense. |
| Trust workload | Reports per active user, review backlog, resolution time and appeals. |

If creator retention or business interest is weak, stop expanding features and investigate the problem. Registration totals and vanity ratings do not prove product-market fit.

## 18. Risk register & failure scenarios

| Risk / severity | Mitigation and remaining uncertainty |
| --- | --- |
| Low creator retention / high | Seed useful feedback and test repeated engagement; activity may still fade after academic deadlines. |
| Ratings manipulation / high | Unique eligible raters, reporting, review and configurable rules; higher thresholds alone do not solve abuse. |
| Weak paid demand / high | Free discovery, transparent fees, real business outreach and paid validation; sustainability unproven. |
| Ownership disputes / high | Declarations, attribution, evidence and appeals; no guarantee of originality. |
| Prototype quality / high | Stage labels, evidence and limitations; no guarantee of technical readiness. |
| Scope creep / high | Freeze MVP and require acceptance criteria for changes. |
| Contributor attrition / high | Named owners, code reviews, documentation and backup maintainers. |
| Privacy and security / high | Threat model, access tests, upload controls, incident process. |
| Payment disputes / high | Reconciliation, refund policy, reliable callbacks and customer support. |

Failure scenario to review: a creator earns a badge through classmates, publishes a copied prototype, receives a business inquiry, and the external deal fails. Projectify must distinguish genuine evaluation from manipulation, act on ownership reports, avoid presenting the badge as skill certification, and handle platform misconduct without guaranteeing external compensation.

## 19. Open decisions for the founder

The following questions are intentionally unresolved. Ask the founder to select one option per question or propose an alternative; do not silently finalize them.

| Decision | Options to evaluate |
| --- | --- |
| Q01 Account model | Separate accounts / one identity with profiles / approved business activation. |
| Q02 Project allowance | Five active / five lifetime / additional paid / unlimited with limits. |
| Q03 Idea evidence | Ideas excluded / structured proposal / unrestricted idea listings. |
| Q04 Creator rating target | Direct ratings / derived project ratings / meaningful-interaction reviews. |
| Q05 Badge policy | Dynamic / periodic / grace period; exact 50-rating eligibility and change policy. |
| Q06 Business pricing | Fixed nominal fee / configurable fee; first release or controlled beta waiver. |
| Q07 Listing duration | 15 / 30 / 60 days / until closed; renewal rules. |
| Q08 Refund policy | No-lead extension / credit / defined refund; rejection and technical failure handling. |
| Q09 Contact | Consent-based external exchange / private in-app messaging. |
| Q10 Team permissions | Owner with confirmed contributors / granular team workspace. |
| Q11 Moderation | Immediate publish with checks / preapproval / selective review. |
| Q12 MVP | Broad P0 / narrower pilot; payments and collaboration sequencing. |
| Q13 Staffing & budget | Named commitments, weekly hours, maximum burn and support coverage. |

## 20. Independent review brief for Claude Opus

Act as a skeptical senior product strategist, marketplace operator, software architect and security reviewer. Review this dossier as an unvalidated proposal. Do not praise the concept by default, assume market demand, fabricate competitor facts or treat proposed features as approved decisions.

### Required review output

1. Restate the product in one sentence; identify the strongest and weakest assumptions.
2. Produce a contradiction matrix separating founder-confirmed decisions, proposals and unresolved requirements.
3. Evaluate creator retention, business willingness to pay, differentiation and cold-start dynamics independently.
4. Stress-test the rating threshold, badge semantics, originality checks, team permissions and external-deal boundary using realistic abuse scenarios.
5. Propose a smaller MVP with explicit exclusions, acceptance criteria, validation gates and reasons for every cut.
6. Review the architecture, data invariants, payment lifecycle, moderation, privacy and security; identify missing requirements and operational responsibilities.
7. Provide an effort range with assumptions, dependencies, staffing constraints and a contingency; do not guarantee timelines.
8. Rank risks by impact and likelihood; distinguish evidence from speculation and identify blockers to development versus public launch.
9. Ask the founder prioritized, non-repetitive MCQs about genuinely unresolved trade-offs, with a recommended option and rationale.
10. Finish with a go / conditional go / no-go decision for discovery, implementation and public launch separately.

### Review constraint

Preserve the creator-first mission, technical-only scope, nominal listing-fee direction and discovery-only external commercial boundary unless evidence supports challenging them. Explain alternatives and trade-offs rather than silently replacing founder choices.

### Source note

Internal concept source: “projectify description.pdf” (16 December 2026) and subsequent founder clarifications in the Projectify planning conversation. This document is an expanded synthesis, not a verbatim transcription or independent market study.
