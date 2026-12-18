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

## Request pipeline (Task 4 subtask 1)

- **Declaring an endpoint.** Every controller mapping needs a rule. A module registers an `EndpointRules` bean next to its controllers (see `ConfigurationPropertiesConfig` for the feature flags). Anything not declared under `/api` or `/actuator` is refused and answered `404 NOT_FOUND`, exactly like an unknown route. `EndpointRulesTest` walks every handler mapping and fails for an undeclared method and path. `GET` and `HEAD` elsewhere are public because the SPA's static files are served there; a controller mapped there still needs a rule.
- **Errors.** Refusals use the standard error body: `401 SESSION_REQUIRED`, `403 CSRF_INVALID`, `403 FORBIDDEN`, `404 NOT_FOUND`. Never a redirect, a login page or `WWW-Authenticate`.
- **CSRF.** Spring Security's single-page application support (`csrf.spa()`). The token cookie is `XSRF-TOKEN` (`__Host-XSRF-TOKEN` when cookies are Secure), readable by the SPA, `SameSite=Strict`, path `/`; the SPA returns it in the `X-XSRF-TOKEN` header on every state-changing request. The cookie is written when a request resolves the token; from subtask 6 `GET /api/v1/session` does that. Startup fails if a filter chain has no CSRF filter.
- **Sessions.** Nothing creates an HTTP session yet (policy NEVER, request cache off, no form login, Basic or default logout). Spring Boot's generated in-memory user is excluded.
- **Headers.** Content-Security-Policy (same origin only, `frame-ancestors 'none'`, `object-src 'none'`, `base-uri 'none'`), `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, HSTS on HTTPS requests (Spring Security default, one year, subdomains included; review when the domain is chosen). `/api` and `/actuator` answers are `Cache-Control: no-store`; static files keep their current caching (still an open item). No cross-origin access is configured.
- **Client address.** `buildloft.identity.network.trusted-proxies` lists the exact IPv4 or IPv6 addresses of the reverse proxy (no names, ranges or wildcards). Tomcat's remote IP valve honors `X-Forwarded-For` and `X-Forwarded-Proto` only from those peers and takes the right-most address that is not a listed proxy, so a client cannot choose its address. Code reads the client address only from `request.getRemoteAddr()`. With Docker Compose, give the Caddy container a fixed address on the backend network and list it here. Production refuses to start without the setting; every environment refuses the unspecified address, `server.forward-headers-strategy` other than `none`, and `server.tomcat.remoteip.*` settings. Review the setting before adding a CDN, load balancer or second proxy (FR-ID-077).
- **Cookies.** `buildloft.identity.cookie.secure` (default true; the local profile sets false; production refuses false) controls Secure and the `__Host-` prefix together.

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
