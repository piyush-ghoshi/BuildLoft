# Requirements Document

Feature: identity (Task 4). DRAFT FOR FOUNDER REVIEW.

Status: **PROPOSED. Not approved.** Task 4 is a three-gate task (DEC-003: authentication, authorization, privacy). Nothing in this document is implemented. No design, no tasks and no code exist until the founder approves these requirements. Every item marked **DECISION** needs a founder answer before design starts; each has a recommendation and the trade-off.

Related decisions: DEC-003 (approval gates), DEC-004 (one account, optional profiles), DEC-016 (email layer), DEC-017 (no domain assumed), DEC-018 (email-verified users rate), DEC-020 (founder is primary moderator), DEC-021 (email verification is not identity verification). Related risks: RISK-003, RISK-004, RISK-006, RISK-025, RISK-027.

## Introduction

Task 4 gives BuildLoft accounts: sign-up, email verification, login and logout, password reset, and the session that proves who a request is from. It produces one thing for later tasks: a trustworthy answer to "which account is this request from, and is its email verified?". It does not decide what an account may do (capabilities and roles are Task 5) and it does not build profiles, projects, ratings or moderation.

The first email-sending feature in the product is built here, on the Task 3 email layer. Task 3 left two obligations for this task: rate limit by network address before calling `EmailService.enqueue` (RISK-027), and answer identically whether or not an address already has an account.

### Actors

- **Visitor:** has no session.
- **Account holder:** has an account; email verified or not.
- **Attacker:** guesses passwords, enumerates accounts, floods email, hijacks sessions, forges requests from another site, or creates many accounts.
- **Operator (founder):** needs to see security events without seeing secrets.

### Scope

In scope: account creation with email and password; email verification; login, logout and session lifecycle; password reset; password policy and storage; rate limiting and abuse controls for these endpoints; CSRF protection; security event record; the SPA screens for these flows; the Spring Security foundation with deny-by-default.

Out of scope (each belongs elsewhere or is deferred): roles, capabilities and admin MFA enforcement (Task 5, but see Requirement 12); profiles and display names (Task 5); email-address change; account deletion and recovery (later task, but this model must not make it hard, Requirement 10); social login; passkeys; multi-factor authentication for ordinary users; CAPTCHA; identity verification (DEC-021, deferred); a real email provider.

## Glossary

- **Account:** the login identity: normalized email, password hash, state. Not a profile.
- **Email verified:** the holder has proven control of the address by using a token we mailed. It never means identity verified (DEC-021). The UI and the code say "email verified".
- **Session:** a server-side record linked to a random identifier in an HttpOnly cookie.
- **Token:** a single-use random value mailed to an address (verification or reset). Only a hash is stored.
- **Network key:** a keyed hash of the client network address, used for throttling. The raw address is not stored.

## Requirements

### Requirement 1: Sign-up

**User Story:** As a visitor, I want to create an account with my email and a password, so that I can use BuildLoft.

#### Acceptance Criteria

1.1 [FR-ID-001] WHEN a visitor submits a valid email address and an acceptable password, THE Identity Service SHALL create an unverified account, store only a password hash, and queue a verification email through the email layer in the same transaction.
1.2 [FR-ID-002] THE Identity Service SHALL treat email addresses as case-insensitive for uniqueness, SHALL enforce uniqueness with a database constraint, and SHALL reject two concurrent sign-ups for the same address so that exactly one account exists.
1.3 [FR-ID-003] THE Identity Service SHALL give the same HTTP status, body and similar response time to a sign-up for an address that already has an account as to a sign-up for a new address, and SHALL NOT reveal which case occurred in the response. When the address already has an account, the email it receives SHALL say so and point to login and password reset.
1.4 [FR-ID-004] THE Identity Service SHALL validate input on the server: address syntax and length through the address validator of the email layer, password rules from Requirement 3, and a request size limit, and SHALL answer invalid input with the standard error contract and no stack trace.
1.5 [FR-ID-005] THE Identity Service SHALL record the terms and privacy document versions the visitor accepted. (The documents do not exist yet; the stored value is configuration. See DECISION D-10.)

### Requirement 2: Email verification

**User Story:** As an account holder, I want to confirm my email address, so that I can do the things that need a verified address, such as rating.

#### Acceptance Criteria

2.1 [FR-ID-010] WHEN an account is created or a verification email is requested again, THE Identity Service SHALL create a token of at least 256 bits from a secure random source, store only its hash, and mark every earlier unused verification token of that account as replaced.
2.2 [FR-ID-011] THE Identity Service SHALL accept a verification token once, within a configured lifetime (proposed 24 hours), and SHALL answer an expired, used, replaced or unknown token with the same generic failure.
2.3 [FR-ID-012] WHEN a valid token is used, THE Identity Service SHALL set the account to email verified with the time, in one transaction, and SHALL work correctly when the same link is opened twice or from two tabs at once.
2.4 [FR-ID-013] THE verification link SHALL carry the token in the URL fragment, not in the path or query, SHALL be built by the email layer's link helper, and the page SHALL send the token in a POST body and set a no-referrer policy, so the token does not reach server logs, proxies or other sites.
2.5 [FR-ID-014] THE resend operation SHALL be limited per address, per network key and globally by the email layer limits and by an endpoint limit, and SHALL give the same response whether or not the address has an unverified account.
2.6 [FR-ID-015] WHILE an account is not email verified, THE Identity Service SHALL expose that state to later features as a plain fact. What an unverified account may do is decided by those features, and enforced on the server.

### Requirement 3: Password policy and storage

**User Story:** As an account holder, I want my password stored safely and my choices to be sensible, so that a stolen database does not give attackers my password.

#### Acceptance Criteria

3.1 [FR-ID-020] THE Identity Service SHALL require a minimum password length (DECISION D-03), accept at least 64 characters and at most 128, accept any Unicode characters including spaces, normalize them consistently, and impose no composition rules and no forced periodic change.
3.2 [FR-ID-021] THE Identity Service SHALL reject a password that is on a list of commonly used or breached passwords (DECISION D-04), or that contains the account's email local part, and SHALL tell the user why.
3.3 [FR-ID-022] THE Identity Service SHALL hash passwords with Argon2id at or above the OWASP minimum (19 MiB, 2 iterations, parallelism 1), with a unique salt per password, parameters stored in the hash and set by configuration, and SHALL rehash at login when the stored parameters are weaker than the configured ones.
3.4 [FR-ID-023] THE Identity Service SHALL bound the number of password hashes computed at once, so a login flood cannot exhaust CPU or memory, and SHALL answer with a retry-later status when the bound is reached.
3.5 [FR-ID-024] THE Identity Service SHALL never log, return, cache or store a password in plain text, in an exception message or in a request log, and SHALL refuse to start in production with weaker hash parameters than the minimum.

### Requirement 4: Login and logout

**User Story:** As an account holder, I want to sign in and out, so that I can use the product and end my session.

#### Acceptance Criteria

4.1 [FR-ID-030] WHEN a visitor submits a correct email and password, THE Identity Service SHALL create a new session identifier (never reusing one that existed before login), and set it in an HttpOnly cookie.
4.2 [FR-ID-031] THE Identity Service SHALL answer a wrong password, an unknown address and a disabled account with the same status and message, and SHALL do the same amount of hashing work for an unknown address (a dummy hash) so response time does not reveal which case occurred. This SHALL be verified by a timing test with a stated tolerance.
4.3 [FR-ID-032] THE session cookie SHALL be HttpOnly, Secure outside local development, SameSite=Lax or stricter, scoped to the site root and without a Domain attribute (so it works for any future domain, DEC-017), and in production SHALL use the `__Host-` prefix.
4.4 [FR-ID-033] THE Identity Service SHALL end a session after an idle timeout and an absolute lifetime (DECISION D-06), both configurable, and on logout SHALL delete the server-side session so the cookie stops working at once.
4.5 [FR-ID-034] WHERE a visitor has no session, THE application SHALL deny every endpoint that is not explicitly public (deny by default), and a test SHALL fail if a new endpoint is added without a stated access rule.
4.6 [FR-ID-035] A login by an account that is not email verified SHALL succeed (DECISION D-05) and the session SHALL carry the unverified state.

### Requirement 5: Password reset

**User Story:** As an account holder who forgot my password, I want to reset it by email, so that I can regain access without support.

#### Acceptance Criteria

5.1 [FR-ID-040] WHEN a reset is requested, THE Identity Service SHALL give the same response whether or not the address has an account, SHALL send a reset email only when it does, and SHALL take similar time in both cases (verified by a timing test).
5.2 [FR-ID-041] THE reset token SHALL have at least 256 bits, be stored only as a hash, be single use, last a configured time (proposed 30 minutes), and a newer request SHALL replace older unused ones.
5.3 [FR-ID-042] WHEN a reset succeeds, THE Identity Service SHALL set the new password under the rules of Requirement 3, end every session of the account, invalidate every other reset token, mark the email as verified (the token proves control of the mailbox), send a "your password was changed" email to the address, and SHALL NOT sign the user in automatically.
5.4 [FR-ID-043] THE reset link SHALL follow the same URL, referrer and logging rules as the verification link (criterion 2.4).
5.5 [FR-ID-044] THE reset endpoint SHALL be limited like the other email-sending endpoints (Requirement 7), and a reset request SHALL never reveal whether the address exists, including through the email limits.

### Requirement 6: Sessions and CSRF

**User Story:** As an account holder, I want other websites unable to act as me, and a stolen cookie to be limited in what it can do.

#### Acceptance Criteria

6.1 [FR-ID-050] THE application SHALL protect every state-changing request with CSRF protection suitable for a single-page application served from the same origin, and a request without a valid token SHALL fail with the standard error contract.
6.2 [FR-ID-051] THE session store SHALL be PostgreSQL (so sessions survive a restart and a deploy and can be ended by the server), with the session identifier random and unguessable, and no session data in a client-readable cookie or token.
6.3 [FR-ID-052] THE application SHALL send security headers on responses (content security policy, frame protection, content type sniffing protection, referrer policy), and SHALL keep the existing health endpoint reachable without a session.
6.4 [FR-ID-053] AFTER a password reset, THE Identity Service SHALL end all sessions of the account. THE account holder SHALL be able to end all other sessions while signed in (the same operation as "log out everywhere").
6.5 [FR-ID-054] THE expired-session and expired-token cleanup SHALL run through the job queue and the retention task mechanism of Task 3, in bounded batches.

### Requirement 7: Rate limiting and abuse resistance

**User Story:** As the founder, I want guessing, enumeration and email flooding to be slow and visible, without letting an attacker lock real users out.

#### Acceptance Criteria

7.1 [FR-ID-060] THE application SHALL limit sign-up, login, verification resend, reset request, reset completion and verification by network key, and SHALL do so before it calls the email layer (RISK-027), with limits in configuration and on each endpoint.
7.2 [FR-ID-061] THE login limit SHALL combine a limit per network key, a limit per account and network key pair, and a soft delay per account that grows with failures. A failed-login count per account alone SHALL NOT lock the account (that would let anyone lock out a victim); the account remains usable from a network key with no recent failures. (DECISION D-07.)
7.3 [FR-ID-062] THE network key SHALL be computed from the client address that the server trusts, using a keyed hash. THE server SHALL accept forwarded-address headers only from a configured trusted proxy, and SHALL ignore them otherwise; IPv6 addresses SHALL be grouped by their /64 prefix. A test SHALL show that a spoofed forwarded header from an untrusted client does not change its key. (DECISION D-08.)
7.4 [FR-ID-063] THE throttle counters SHALL be stored in PostgreSQL, bounded in size and retention, with no Redis or other new infrastructure, and SHALL stay exact for one network key under concurrent requests and bounded for the global total, as measured for the email limits in Task 3.
7.5 [FR-ID-064] WHEN a limit is hit, THE application SHALL answer with a retry-later status and the standard error contract, the same for existing and unknown accounts.
7.6 [FR-ID-065] THE application SHALL expose a seam for a bot challenge (CAPTCHA) on sign-up without implementing one. (DECISION D-09.)

### Requirement 8: Security events and privacy

**User Story:** As the founder, I want a record of security-relevant events without personal data in logs.

#### Acceptance Criteria

8.1 [FR-ID-070] THE Identity Service SHALL record security events: sign-up, verification, login success, login failure, logout, password reset requested, reset completed, sessions ended, throttle triggered. Each has the account id when known, the event type, the time and the network key, and never a password, token or raw address. (DECISION D-11.)
8.2 [FR-ID-071] THE event record SHALL be deleted after a configured retention (proposed 90 days) in bounded batches, and its network keys SHALL be removed earlier than the events themselves (proposed 7 days).
8.3 [FR-ID-072] THE application logs SHALL carry no email address, password, token or session identifier for these flows, shown by a log capture test like `EmailLogLeakTest`, including during failures.
8.4 [FR-ID-073] THE stored personal data SHALL be limited to the normalized email address, the password hash, state timestamps, the accepted document versions and the events above. No name, phone number or date of birth is collected in Task 4.

### Requirement 9: Single-page application flows

**User Story:** As a visitor, I want clear screens for these flows that work on a phone, with a keyboard and with a screen reader.

#### Acceptance Criteria

9.1 [FR-ID-080] THE SPA SHALL provide sign-up, login, "check your email", verify, forgot password and reset screens, loading and error states, and no password or token in the browser's local storage, session storage or URL query.
9.2 [FR-ID-081] THE screens SHALL be reachable by keyboard, use labelled fields, announce errors to assistive technology, set `autocomplete` values that let password managers work, and show the password rule and a strength hint before submission.
9.3 [FR-ID-082] THE screens SHALL say "email verified", never "verified" alone (DEC-021), and SHALL not claim an account exists or does not exist.
9.4 [FR-ID-083] THE new routes SHALL stay within the existing bundle budgets, or the budget change SHALL be reported (RISK-015).

### Requirement 10: Data model for later tasks

**User Story:** As the product owner, I want the account model to survive later features without a rewrite.

#### Acceptance Criteria

10.1 [FR-ID-090] THE account SHALL have a stable internal identifier that no public URL or API exposes, an account state (active, disabled), and no role or capability column. Roles and capabilities arrive in Task 5 as separate data (DEC-004).
10.2 [FR-ID-091] THE account data SHALL be separable from profile data and removable per account, so account deletion and anonymized ratings (RISK-006) can be added later without changing sign-in tables.
10.3 [FR-ID-092] THE migration SHALL be an appended file (the first pushed migrations are immutable and pinned by `PushedMigrationsTest`, whose hash list is extended in the same change).

### Requirement 11: Verification and operations

**User Story:** As the founder, I want evidence that these controls work, not a claim.

#### Acceptance Criteria

11.1 [FR-ID-100] THE test suite SHALL run on a real PostgreSQL and SHALL cover: concurrent sign-up for one address, double use of a verification and a reset token, token expiry and replacement, session fixation (the identifier changes at login), CSRF failure, logout invalidation, reset ending all sessions, enumeration equality for sign-up, login and reset (status, body and timing tolerance), spoofed forwarded headers, throttle exactness under concurrent requests, hashing concurrency bound, upgrade rehash, no secret in logs, cookie flags, and deny by default.
11.2 [FR-ID-101] THE tests SHALL use the Mailpit end-to-end path at least once for each email type (verification, reset, "already registered", "password changed").
11.3 [FR-ID-102] THE measured p95 of login and sign-up on the baseline machine SHALL be reported with hashing included and compared with the 300 ms budget, with cold and warm runs separate, and the memory cost of the maximum number of concurrent hashes SHALL be reported.
11.4 [FR-ID-103] THE production configuration guard SHALL refuse to start when the cookie is not Secure, the trusted proxy setting is missing while a proxy is configured, or the hash parameters are below the minimum.
11.5 [FR-ID-104] THE feature SHALL add only the dependencies listed in the approved design (expected: Spring Security, Spring Session JDBC, a library for Argon2id), each checked in CI by the dependency scan, and no new service.

### Requirement 12: Constraints that protect later tasks

**User Story:** As the founder, I want Task 4 not to create openings that Task 5 and Task 10 must close.

#### Acceptance Criteria

12.1 [FR-ID-110] THE Identity Service SHALL NOT create any administrator or moderator capability. No endpoint, seed, property or SQL SHALL grant one, and a test SHALL assert there is none, because multi-factor authentication for privileged accounts is required before any such capability exists (security.md) and is not part of this task.
12.2 [FR-ID-111] THE authentication model SHALL allow a second factor to be added later for chosen accounts without changing the session or the password storage.

## Challenged assumptions

| Assumption in the roadmap or earlier notes | Challenge | Proposed handling |
|---|---|---|
| "Sign-up, verification, login, reset" is one small task | It is the largest attack surface in the product and the foundation of every later authorization check. Tasks 5 to 14 are only as safe as this one | Keep the full three-gate process. Do not split off "quick" parts such as login without the rest |
| JWT or session cookie, "secure sessions/tokens" (dossier) | JWTs cannot be revoked without a server-side list, which is a session table anyway. The SPA is same-origin | Server-side sessions in PostgreSQL (D-01) |
| "Rate limit sign-up, login" (security.md) | A rate limit needs a trustworthy client address. Behind a reverse proxy, the address comes from a header that anyone can forge unless proxies are trusted explicitly | Trusted-proxy rule with a spoofing test (Requirement 7.3, D-08) |
| Lock the account after N failures | Lets anyone lock a victim out. Also a way to harass | Per network-key and pair limits plus a delay; no account lock (D-07) |
| Email-verified users may rate (DEC-018) | Email verification is a weak barrier: one person can make many mailboxes, and `+` aliases give many addresses at one mailbox. A single account used to rate is a cheap attack | Not solved in Task 4. Recorded so Task 14 designs pattern detection with this in view, and D-09 (bot challenge) stays open |
| 8-character minimum is standard | Current NIST guidance for password-only login is 15 characters, with no composition rules | D-03 |
| "Verified" accounts | DEC-021: never say "verified" alone | Wording rule in 9.3 |
| Reset should auto-login | An attacker with mailbox access gets a session without a password | No auto-login (5.3) |
| Send an email to every address that asks for reset | Email bombing and enumeration | Send only for known accounts; same response; the Task 3 limits still bound it (5.1, 5.5) |
| Cookie `Domain=` shared across subdomains | Breaks DEC-017 (domain unknown) and widens exposure | No Domain attribute and `__Host-` in production (4.3) |
| Adding Spring Security is a small dependency | It changes every endpoint to deny-by-default and affects existing tests and the health endpoint, the SPA's static files and the feature flag endpoint | Treated as part of the work; 4.5 and 6.3 name it; existing tests must still pass |

## Decisions needed from the founder

| ID | Decision | Options | Recommendation | Why it matters |
|---|---|---|---|---|
| D-01 | Authentication mechanism | (a) server-side session in PostgreSQL via Spring Session JDBC, (b) JWT, (c) custom session table | **(a)** | Revocable, same origin, framework code instead of ours. (b) cannot end a stolen session without a server list. (c) breaks "framework primitives only". Adds the Spring Session dependency |
| D-02 | Password hash | (a) Argon2id (OWASP first choice: 19 MiB, 2 iterations, parallelism 1), (b) bcrypt cost 10 or more (acceptable, legacy), (c) scrypt | **(a)** | Needs the Bouncy Castle library through Spring Security. Memory use is bounded by the concurrency cap in 3.4. bcrypt cuts input at 72 bytes, which conflicts with long passphrases |
| D-03 | Minimum password length | (a) 15 (NIST 800-63B-4 for password-only login), (b) 12, (c) 8 | **(a)**, with clear screen guidance that a short phrase works | The pilot has no second factor, so NIST's lower value of 8 does not apply. 12 or 8 is friction-saving but is a documented deviation. Rating and reputation make accounts worth attacking |
| D-04 | Weak and breached password check | (a) bundled list of common passwords, offline, (b) Have I Been Pwned range API (sends 5 hash characters, needs a third party at sign-up and fails open or closed), (c) both later | **(a) now**, (b) after the first real users, with a privacy and availability review | (a) has no external call and no privacy cost, and checks a smaller set. Licence of the chosen list to be verified in design |
| D-05 | Login before email verification | (a) allowed, unverified state visible, (b) blocked until verified | **(a)** | Lets users resend or fix mistakes and complete profile later. Rating and publishing remain blocked for unverified accounts, enforced on the server by later tasks. (b) simplifies reasoning and frustrates users who mistype an address |
| D-06 | Session lifetime | Idle timeout and absolute lifetime | Idle 2 hours, absolute 14 days, no "remember me" | Shorter is safer, longer is easier for students on shared lab machines. Configurable either way |
| D-07 | Login throttling | (a) per network key, per pair, soft per-account delay, no lock, (b) lock account after N failures | **(a)** | (b) creates a denial-of-service on any victim |
| D-08 | Client address behind a proxy | Which proxy sits in front (Caddy on the VPS per DEC-015), and how many hops to trust | Trust only the configured proxy address, one hop, ignore headers otherwise | A wrong setting makes the rate limit useless or spoofable. Needs your confirmation of the deployment shape |
| D-09 | Bot challenge on sign-up | (a) none in Task 4, seam only, (b) CAPTCHA now (third party, privacy and accessibility cost) | **(a)**, revisit if abuse appears in the pilot | DEC-018 makes a verified email the only rating barrier, so mass account creation is a real risk (RISK-004) |
| D-10 | Terms, privacy and age | Which versions to record, a minimum age, and whether sign-up requires an age declaration | Record accepted versions as configuration now; you decide the age rule with legal advice | India's data protection law has rules about minors' data. I cannot give legal advice. The sign-up form may need an age statement before launch. Not needed to build, needed before real users |
| D-11 | Security event retention | Events 90 days, network keys 7 days | As proposed | Privacy against investigation. Network keys are keyed hashes, still personal data |
| D-12 | Notify on password change | Send "your password was changed" email | **Yes** (5.3) | Cheap and useful. Uses one more email per reset, inside the existing limits |
| D-13 | Social login and passkeys | Defer | **Defer** | GitHub login would help students and avoids passwords, but adds a third-party identity, account-linking rules and new attack paths. A later requirement, its own approval |

## Not decided here (and why)

- **Admin multi-factor authentication:** required by `security.md` before any privileged account. Task 4 creates no privileged capability (12.1). The task that introduces roles (Task 5 or the moderation task) must include it, or must not grant the role. That is a rule for that task's requirements.
- **Account deletion and email change:** later. Task 4 only keeps the data model ready (10.1, 10.2).
- **A real sending domain:** the verification link base URL is configuration (DEC-017). Real delivery needs the domain, the provider and a staging send test (RISK-028).

## What I need from you

Answers to D-01 to D-13 (or "accept all recommendations"), and any requirement you want changed or removed. After that I will write the design and the task list for approval. No code starts before that approval.
