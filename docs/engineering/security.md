# Security, privacy and AI guardrails

## Core rules

- Deny by default. Check object-level authorization on every request. Test horizontal and vertical access violations and ID guessing.
- HttpOnly session cookie with CSRF protection, since the backend serves the SPA from the same origin. Framework primitives only, no custom cryptography. MFA for admins.
- Validate input server-side. Use parameterized SQL. Sanitize rich text. Restrict upload type and size and use generated file names.
- Rate limit sign-up, login, reports, ratings and uploads.
- Collect the minimum personal data. Contact details are shared only by consent.
- Keep secrets out of Git and logs. Use separate environment configuration.
- Run dependency and vulnerability scans in CI.
- Write a threat model before beta.
- Before public launch: terms, privacy policy, grievance contact, age policy and a legal review. Reviewing is the founder's responsibility; AI guidance is not legal clearance.

## Moderation and trust

Automated flags never remove content or suspend users on their own. Moderator permissions are limited, every action is audited with a reason code, and refunds and payments are separated from routine moderation.

## AI analyzer

- Optional and feature-flagged. The pilot launches without it.
- Zero API spend. Provider-independent interface. Groq is the initial candidate.
- Explicit consent and a per-project opt-out. Server-side keys. Send only the minimum project text.
- Validate responses against a schema. Apply per-user, per-project and daily platform quotas.
- Persistent cache keyed by content hash, prompt version, model ID, schema version and policy version. Prevent duplicate in-flight analyses. Run in background jobs.
- Show a static guidance checklist when AI is off, failing or over quota.
- No paid fallback and no key rotation to evade limits.
- Store results in a separate `ai_analyses` table, labelled AI-generated in the UI. Exclude them from human-feedback metrics, reputation and verification. AI never affects moderation, ratings or ranking.
- Treat project text as untrusted data. Give the model no tools.
- Before implementation, verify Groq terms, processing location, model availability and the account's Limits page. As read on 2026-12-18 (unverified for this account): Groq states inference data is not retained by default except up to 30 days of reliability and abuse logs unless Zero Data Retention is enabled, and stored data is in the US. The public rate-limit page showed, for some models, 100 requests a day and about 200K tokens a day.
