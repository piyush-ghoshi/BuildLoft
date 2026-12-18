# Requirements Document

Feature: identity (Task 4). **Gate 1, revised 2026-12-19 for founder review.** Founder decisions D-01 to D-13 are approved (DEC-024) and applied. Amendments A to G are applied. Task 4 stays a three-gate task (DEC-003): Gate 1 requirements (this file), Gate 2 design ([design.md](design.md), drafted for review), Gate 3 task breakdown (not started). **Nothing is implemented. There is no migration, no new dependency, no code.**

Items still needing a founder answer are marked **OPEN** and collected in the last section.

Related decisions: DEC-003, DEC-004, DEC-016, DEC-017, DEC-018, DEC-020, DEC-021, DEC-023, DEC-024. Related risks: RISK-003, RISK-004, RISK-006, RISK-025, RISK-027, RISK-030.

## Introduction

Task 4 gives BuildLoft accounts: sign-up, email verification, login and logout, password reset, password change, and the session that proves which account a request comes from. For later tasks it produces one reliable answer to "which account is this, is it active, and is its email verified?", and the reusable primitives that enforce it on the server.

It is the first feature that sends email, built on the Task 3 email layer. Task 3 left two obligations: rate limit by network address before calling `EmailService.enqueue` (RISK-027) and answer identically whether or not an address has an account.

### Actors

- **Visitor:** no session.
- **Account holder:** has an account; email verified or not.
- **Mailbox owner:** controls an email address. May or may not be the person who typed it into a sign-up form.
- **Attacker:** guesses passwords, enumerates accounts, pre-registers someone else's address, floods email, steals or forges sessions, creates many accounts.
- **Operator (founder):** needs security events without secrets.

### Scope

In scope: account creation; email verification with protection against pre-registration; login, logout variants and session lifecycle; password reset; authenticated password change; password policy and storage; layered throttling and abuse controls for these endpoints; CSRF; security events; versioned policy records; the SPA screens; Spring Security with deny by default; the verification state and the primitives later tasks use to require it.

Out of scope: roles, capabilities, administrator and moderator accounts (Task 5; and MFA must exist first, D-13); profiles; email-address change; account deletion and recovery (the data model must allow them); social login; passkeys; multi-factor authentication; CAPTCHA (extension point only, D-09); identity verification (DEC-021); real email delivery; legal documents.

## Glossary

- **Account:** the login identity: normalized email, password hash, state, verification state. Not a profile.
- **Email verified:** the holder proved control of the mailbox. It never means identity verified (DEC-021). Code, API and screens say "email verified".
- **Session:** a server-side row in PostgreSQL referenced by a random identifier in an HttpOnly cookie.
- **Credentials version:** a counter on the account that changes whenever the password changes. A session created under an older version is dead.
- **Token:** a single-use proof mailed to an address (verification or reset). See Requirement 9.
- **Network key:** a keyed hash of the client's trusted network address (IPv6 grouped by /64), used only for throttling and events.
- **Known network (for an account):** a network key from which that account had a successful login within the last 7 days.
- **Shared-network reference:** 100 genuine users behind one network key (a college), the load the thresholds must tolerate (see OPEN D-15).

## Requirements

### Requirement 1: Sign-up

**User Story:** As a visitor, I want to create an account with my email and a password, so that I can use BuildLoft.

#### Acceptance Criteria

1.1 [FR-ID-001] WHEN a visitor submits a valid email address, an acceptable password, acceptance of the current terms version, acknowledgement of the current privacy notice version and the age-eligibility statement, THE Identity Service SHALL create an account in state ACTIVE with email not verified, store only a password hash, record the policy records of Requirement 10, and queue a verification email. The password SHALL be hashed before the database transaction opens, and the transaction SHALL end with the email enqueue.
1.2 [FR-ID-002] THE Identity Service SHALL treat addresses as case-insensitive for uniqueness, enforce uniqueness with a database constraint, and when two sign-ups for one address run at the same time create exactly one account; the loser SHALL follow the "already registered" path of 1.3.
1.3 [FR-ID-003] THE Identity Service SHALL give a sign-up for an address that already has an account (verified or not) the same status code, body and similar response time as a sign-up for a new address, SHALL perform the same password hashing for both, and SHALL NOT create a session in either case. For an existing address the email it receives SHALL say that an account exists and point to login and to password reset, and SHALL contain no token.
1.4 [FR-ID-004] THE Identity Service SHALL validate input on the server (address syntax and length through the Task 3 address validator, the password rules of Requirement 3, a request body size limit, required policy fields) and answer invalid input with the standard error contract and no stack trace. Differences between validation errors and success reveal nothing about existing accounts.
1.5 [FR-ID-005] THE sign-up endpoint SHALL answer with a generic "registration is closed" status while registration is closed. Registration SHALL default to closed in production, and SHALL open only when the terms, privacy notice and age statement are configured with approved (not placeholder) versions. The application SHALL refuse to start in production with registration open and placeholder versions.
1.6 [FR-ID-006] THE minimum age SHALL be configuration (provisional 18, D-10). THE sign-up form SHALL ask for a statement of eligibility only. THE application SHALL NOT collect a date of birth, government identification or other personal data beyond Requirement 10.4.
1.7 [FR-ID-007] THE sign-up flow SHALL call an extension point (a challenge interface whose default accepts every request) before expensive work, so a risk-based challenge can be added later without changing the flow (D-09). No CAPTCHA is implemented and no device fingerprinting is used.

### Requirement 2: Email verification and pre-registration protection

**User Story:** As a mailbox owner, I want to prove I control my address, and I want nobody who typed my address into a form to gain access to my verified account.

#### Acceptance Criteria

2.1 [FR-ID-010] THE verification link SHALL open an SPA page that changes no state. Reading the link, opening the page and any `GET` SHALL never mark an email verified, consume a token, delete an account or end a session. The token SHALL travel in the URL fragment, the page SHALL remove it from the address bar and history immediately after reading it (`history.replaceState`), hold it only in memory, and send it in a `POST` body.
2.2 [FR-ID-011] TO complete verification, THE Identity Service SHALL require the mailbox owner to type the account password on the verification page and press a button. A wrong password SHALL NOT consume the token and SHALL count toward the throttles of Requirement 8. (OPEN D-14: the alternative is a passwordless sign-up, described in the design.)
2.3 [FR-ID-012] THE verification page SHALL offer a separate "I did not create this account" action that needs only the token. WHEN used, and while the account is still unverified, THE Identity Service SHALL delete the account with its sessions, tokens and policy records, record a security event, and let the mailbox owner register normally afterwards.
2.4 [FR-ID-013] **Pre-registration scenario.** GIVEN an attacker creates an unverified account for the victim's address with a password only the attacker knows, and logs in (a restricted session exists), WHEN the mailbox owner opens the verification link, THEN: (a) the owner cannot verify the account without that password; (b) the account stays unverified and the attacker's session stays restricted; (c) if the owner uses "I did not create this account", the account, the attacker's password and the attacker's session are all gone, and the attacker's next request is refused; (d) if the owner instead resets the password, the password is replaced, the email is marked verified, and every session including the attacker's ends; (e) at no point does the owner's click give the attacker a verified account or any authority; (f) the attacker cannot verify without the token. An automated integration test SHALL run this scenario end to end, and a second test SHALL run the honest case (the registrant verifies with their own password and becomes email verified).
2.5 [FR-ID-014] A verification token SHALL work once. Submitting it twice, from two tabs or concurrently SHALL verify the account once, and SHALL answer every other attempt with the generic failure of 9.4.
2.6 [FR-ID-015] A resend of the verification email SHALL be limited per address, per network key and per endpoint, and SHALL answer identically whether or not the address has an unverified account. It SHALL not create a token when the email layer reports the request throttled or suppressed (see 9.7).
2.7 [FR-ID-016] THE Identity Service SHALL delete an account that has stayed unverified for a configured time (provisional 30 days, OPEN D-17) through a retention task, so an attacker cannot hold someone's address indefinitely. Its sessions and tokens go with it.
2.8 [FR-ID-017] WHILE an account is not email verified, THE Identity Service SHALL expose the fact to later features through the primitives of Requirement 12, and SHALL NOT decide what later features allow beyond Requirement 12.
2.9 [FR-ID-018] A scanner that fetches the link, follows it in a headless browser, or replays any `GET` SHALL cause no state change. A test SHALL replay the link and every token-bearing `GET` and show the account, tokens and sessions unchanged, and SHALL show that the state-changing endpoints need a `POST` with the CSRF header.

### Requirement 3: Password policy and storage

**User Story:** As an account holder, I want sensible rules that work with password managers, and I want my password stored safely.

#### Acceptance Criteria

3.1 [FR-ID-020] THE Identity Service SHALL require 15 to 128 characters (D-03), counted as Unicode code points after NFKC normalization, accept any Unicode text including spaces, not trim it, and apply no composition rules and no periodic change rule. The frontend and the backend SHALL use the same rule, the backend being authoritative, and both test suites SHALL pass the same shared fixture file of accepted and rejected examples (combining characters, emoji, full-width forms, long inputs).
3.2 [FR-ID-021] THE Identity Service SHALL reject a password containing an ASCII control character (U+0000 to U+001F, U+007F) or an invalid surrogate, and SHALL reject passwords longer than 128 code points before hashing.
3.3 [FR-ID-022] THE Identity Service SHALL compare the complete normalized, case-folded password with a set of weak, compromised and context-specific candidates, and reject only an exact match. The candidates are: a bundled blocklist (3.4), the account's full email address, its local part and its domain, and the service names. It SHALL NOT reject a password for merely containing part of the email address. It SHALL also reject a password that is one character repeated or a short unit of up to four characters repeated to fill the length. The message SHALL say the password is too easy to guess without revealing which rule matched.
3.4 [FR-ID-023] THE bundled blocklist SHALL be a local resource with a documented source, licence, retrieval date, entry count, filtering rule, coverage limitations and update strategy. It SHALL contain only entries of at least 15 code points (shorter ones are already rejected by length). No password SHALL be sent to any external service. Checking against an external breached-password service is deferred to a separate privacy and availability review.
3.5 [FR-ID-024] THE Identity Service SHALL hash passwords with Argon2id (D-02) at no less than 19 MiB of memory, 2 iterations and parallelism 1, with a unique random salt, the parameters stored with each hash and set by configuration, and SHALL rehash at login, outside any transaction, when the stored parameters are weaker than the configured ones. Parameters SHALL NOT be weakened to meet a latency target.
3.6 [FR-ID-025] THE Identity Service SHALL limit the number of password hashes running at once to a configured number chosen from measured memory and CPU, SHALL make a request wait for a permit for at most a configured short time, and SHALL then answer with a retry-later status. No database connection and no transaction SHALL be held while a password is hashed or verified.
3.7 [FR-ID-026] THE application SHALL never write a password, its normalized form or its hash to a log, an error message, a security event, a cache or a response, and SHALL refuse to start in production with Argon2id parameters below the minimum.
3.8 [FR-ID-027] THE implementation SHALL benchmark hashing on the baseline machine (duration cold and warm, memory per concurrent hash, permits chosen) and report it before the permit limit is fixed.

### Requirement 4: Login, logout and session lifecycle

**User Story:** As an account holder, I want to sign in and out, and I want my session to end when it should.

#### Acceptance Criteria

4.1 [FR-ID-030] WHEN a visitor submits a correct email and password, THE Identity Service SHALL create a new session identifier (never reusing one that existed before login) and set it in an HttpOnly cookie. The session SHALL hold only the account identifier, the credentials version, the creation time, the authentication time and the authentication method, as plain values.
4.2 [FR-ID-031] THE Identity Service SHALL answer a wrong password, an unknown address and a disabled account with the same status and message, and SHALL do the same hashing work for an unknown address (a dummy hash), so neither the response nor its time reveals which case occurred. A timing test with a stated tolerance SHALL verify this.
4.3 [FR-ID-032] THE session cookie SHALL be HttpOnly, Secure outside local development, SameSite=Lax or stricter, with path `/` and no Domain attribute (DEC-017), and in production SHALL carry the `__Host-` prefix.
4.4 [FR-ID-033] THE session SHALL end after 2 hours without activity and 14 days after creation (D-06), both configurable. Continued activity SHALL NOT extend the absolute lifetime. There is no remember-me.
4.5 [FR-ID-034] THE Identity Service SHALL provide three distinct operations: **log out this session** (ends only the current session); **log out all other sessions** (ends every session of the account except the current one); **log out everywhere** (ends every session including the current one). Password reset ends every session. All take effect on the next request.
4.6 [FR-ID-035] THE application SHALL deny every endpoint that is not explicitly declared public, and a test SHALL fail when an endpoint exists without a declared access rule (deny by default).
4.7 [FR-ID-036] A login by an account that is not email verified SHALL succeed and the session SHALL be restricted by Requirement 12.
4.8 [FR-ID-037] A disabled account SHALL lose authenticated access on its next request, including requests that were already authenticated, and SHALL NOT be re-enabled by a password reset or a verification.
4.9 [FR-ID-038] Authentication failures on API routes SHALL answer with the standard JSON error contract (401 or 403), never a redirect or an HTML page.

### Requirement 5: Password reset

**User Story:** As an account holder who forgot my password, I want to reset it by email without support.

#### Acceptance Criteria

5.1 [FR-ID-040] WHEN a reset is requested, THE Identity Service SHALL give the same response and similar time whether or not the address has an account, SHALL send a reset email only for an active account, and SHALL treat a disabled account like an unknown one.
5.2 [FR-ID-041] THE reset token SHALL follow Requirement 9, expire after a configured time (provisional 30 minutes), and become unusable after any password change of the account.
5.3 [FR-ID-042] THE reset page SHALL change no state until the user types a new password and presses a button; the new password SHALL follow Requirement 3.
5.4 [FR-ID-043] WHEN a reset succeeds, THE Identity Service SHALL in one short transaction set the new hash, change the credentials version, end every session of the account, retire every other token of the account, and mark the email verified (the token proves control of the mailbox). It SHALL NOT sign the user in.
5.5 [FR-ID-044] AFTER a successful reset or change the Identity Service SHALL queue a security notification (D-12) in a nested transaction scope, so that a failure to queue it cannot undo the password change. The notification SHALL name the event and the time, tell the account holder what to do if it was not them, and SHALL contain no password and no reusable secret.
5.6 [FR-ID-045] A reset request SHALL be limited like the other email-sending endpoints (Requirement 8) and SHALL never reveal whether the address exists, including through the email layer limits.

### Requirement 6: Authenticated password change

**User Story:** As a signed-in account holder, I want to change my password safely.

#### Acceptance Criteria

6.1 [FR-ID-050] THE Identity Service SHALL provide a password change that requires a valid session, the current password and a new password under Requirement 3. It SHALL NOT accept a session alone.
6.2 [FR-ID-051] ON success it SHALL change the credentials version, end every other session, rotate the current session identifier, queue the notification of 5.5, and record a security event. The current client remains signed in.
6.3 [FR-ID-052] THE operation SHALL be throttled per account and network key, and its password hashes SHALL obey the permit limit of 3.6 and the no-connection rule.
6.4 [FR-ID-053] Changing the email address is out of scope. It is deferred to the task that introduces account settings, with its own requirements, and the data model SHALL not prevent it.

### Requirement 7: Sessions, CSRF and account state

**User Story:** As an account holder, I want other websites unable to act as me, and I want a stolen or outdated session to stop working at once.

#### Acceptance Criteria

7.1 [FR-ID-060] THE application SHALL protect every state-changing request, including sign-up and login before any session exists, with CSRF protection suitable for a same-origin single-page application: a token readable by the SPA and returned in a request header. A request without a valid token SHALL fail with the standard error contract.
7.2 [FR-ID-061] ANONYMOUS requests SHALL NOT create a session row. A test SHALL send many anonymous requests, including failed logins and rejected requests, and find no new session row.
7.3 [FR-ID-062] SESSIONS SHALL live in PostgreSQL through Spring Session JDBC (D-01), with the schema created by an appended Flyway migration, not by automatic initialization. Session attributes SHALL be plain values, never a serialized security context.
7.4 [FR-ID-063] ON every authenticated request THE Identity Service SHALL read the account row by identifier and derive the account state, email verification and authorities from it, not from the session. A session whose credentials version differs from the account's, or whose account is disabled or missing, SHALL be ended and refused. The overhead of this read SHALL be measured (14.1).
7.5 [FR-ID-064] A login and a password reset that run at the same moment SHALL leave no usable session created under the old credentials version. A concurrency test SHALL run this race repeatedly.
7.6 [FR-ID-065] EXPIRED sessions SHALL be removed by a bounded retention task through the Task 3 job maintenance, in batches, with Spring Session's own scheduled cleanup disabled. Expired sessions are already refused on read, so the cleanup interval affects storage only.
7.7 [FR-ID-066] RESPONSES SHALL carry security headers (content security policy, frame protection, no content-type sniffing, a no-referrer policy), responses of the authentication API SHALL not be cacheable, and the health endpoint SHALL stay reachable without a session.
7.8 [FR-ID-067] THE application SHALL assume one origin for the SPA and the API, configure no cross-origin access, and refuse to start in production with the session cookie not Secure.

### Requirement 8: Throttling and abuse resistance

**User Story:** As the founder, I want guessing, enumeration and flooding to be slow and visible, without locking real users out, and without punishing a whole college for one person's behavior.

#### Acceptance Criteria

8.1 [FR-ID-070] THE Identity Service SHALL apply layered controls to sign-up, login, verification, verification resend, reset request, reset completion and password change: (a) a limit per network key; (b) a limit per account identifier and network key together; (c) progressive protection for one account that tightens as failures from many networks accumulate (8.4); (d) global resource protection through the bounded hashing of 3.6 and the Task 3 email caps. It SHALL NOT lock an account permanently because of failed attempts.
8.2 [FR-ID-071] EVERY endpoint limit SHALL be checked before password hashing and before any call to `EmailService.enqueue`. Password hashing SHALL finish before the transaction opens, the enqueue SHALL be the last call in the transaction that takes a lock or can wait, and only short single-row statements (storing the token row, retiring an old token, recording an event) MAY follow it, so enqueue transactions stay short (DEC-023: the global email cap bound depends on it).
8.3 [FR-ID-072] A limit SHALL be enforced by refusing the request with a retry-later status and a retry-after value. It SHALL NOT be enforced by sleeping a request thread, and no database connection SHALL be held while a request waits.
8.4 [FR-ID-073] WHEN failed logins for one account identifier, counted over all networks, pass a threshold, THE Identity Service SHALL refuse attempts from networks that are not known networks of that account and SHALL keep accepting attempts from its known networks (within the per-pair limit). The identifier SHALL be a keyed hash of the normalized address and SHALL be counted for unknown addresses exactly as for known ones, so the behavior reveals nothing about which accounts exist. No attacker can lock the real owner out of a network they have used.
8.5 [FR-ID-074] A test SHALL simulate guessing against one account from many network keys and show that after the threshold the number of password verifications performed stays below a stated bound, and that the owner can still log in from a known network and can still reset the password by email from anywhere.
8.6 [FR-ID-075] THE limits SHALL tolerate the shared-network reference: a test SHALL run 100 distinct genuine users from one network key through sign-up, verification and login within 10 minutes under the recommended defaults and show none is throttled, including by the email layer (OPEN D-15, D-16). A second test SHALL show the same network key still cannot exceed its documented ceiling.
8.7 [FR-ID-076] THE Identity Service SHALL derive the network key from the client address as seen by the server after trusted-proxy handling (D-08): forwarded headers SHALL be honored only from explicitly configured proxy addresses (one hop), ignored otherwise, IPv6 addresses SHALL be grouped by their /64 prefix, and the key SHALL be a keyed hash. Tests SHALL cover a real client address, IPv4, IPv6, a spoofed forwarded header from an untrusted client, a trusted proxy, and a misconfigured proxy setting.
8.8 [FR-ID-077] THE production deployment assumption SHALL be Internet to Caddy to Spring Boot with the backend not reachable from the internet. THE application SHALL refuse to start in production without a configured trusted-proxy setting, or with a setting that trusts every address. If a CDN, load balancer or another proxy is introduced, the trust configuration SHALL be reviewed first.
8.9 [FR-ID-078] THE throttle counters SHALL be stored in PostgreSQL with an atomic increment, SHALL be exact per key under concurrent requests, bounded in size and retention, and SHALL NOT use a single global counter row (no new serialization point). Redis and other new services are not used.
8.10 [FR-ID-079] THE default thresholds SHALL be configuration and SHALL be documented with the measurement or the reasoning that supports them (hash capacity, shared-network reference, email caps), and revised from the implementation measurements.
8.11 [FR-ID-080] THE documentation SHALL state that email-based identity is a weak barrier against mass account creation, and the hand-off list to Task 14 (R15.3).

### Requirement 9: Token protection and the email queue

**User Story:** As the founder, I want verification and reset secrets that survive a database leak, a log leak and a crashed worker.

#### Acceptance Criteria

9.1 [FR-ID-090] NO usable authentication secret SHALL appear in the `email_message` row, a job payload, a dead job, a log line, an exception message, a security event or a metric tag. The email layer SHALL carry only a non-secret token identifier, and the link SHALL be computed from that identifier and a server key at the moment the email is rendered for sending.
9.2 [FR-ID-091] A TOKEN SHALL consist of a 128-bit random identifier from a secure random source and a keyed HMAC-SHA256 over the purpose, the identifier and the account identifier, encoded for a URL. The database SHALL store the identifier, account, purpose, key identifier, credentials version at issue, times and state, and SHALL NOT store the token or any value from which it can be built without the server key.
9.3 [FR-ID-092] THE server key SHALL be a separate configuration value of at least 32 bytes from the environment or a secret store, with a key identifier that allows rotation, required in production, never in the repository, logs or fixtures. A database copy alone SHALL NOT allow anyone to build a valid token. The design SHALL state what an attacker gains from a leaked key and from a leaked database separately.
9.4 [FR-ID-093] WHEN a token is presented, THE Identity Service SHALL check the MAC in constant time, then atomically mark it used only if it is unused, not retired, not expired and its account and credentials version still match, and SHALL answer every failure with the same generic response and similar time.
9.5 [FR-ID-094] THE token lifecycle SHALL be documented from issue to cleanup: issue, queue, deliver (once or repeatedly), use, expire or retire, delete.
9.6 [FR-ID-095] DUPLICATE or repeated delivery of one message (a retry or a worker recovery) SHALL carry the same link, and the second use of a single-use token SHALL fail, so redelivery cannot produce an additional authentication privilege. A test SHALL run the Task 3 duplicate-delivery case.
9.7 [FR-ID-096] AN existing usable token SHALL NOT be invalidated by a request that does not result in a queued email. THE Identity Service SHALL create and store a new token only when the email layer reports the message QUEUED, in the same transaction, and a THROTTLED, SUPPRESSED or DUPLICATE outcome SHALL leave existing tokens untouched and create none.
9.8 [FR-ID-097] UP to 5 live tokens per account and purpose MAY exist at once. Using one retires all others of that account and purpose. Issuing a sixth retires the oldest, only after its own message was queued. Email arrival order SHALL NOT matter: any live token works.
9.9 [FR-ID-098] CONCURRENT requests SHALL keep these rules: two simultaneous resends produce two tokens within the cap; two simultaneous uses of one token succeed once; a reset and a verification do not affect each other's tokens. A concurrency test SHALL cover each.
9.10 [FR-ID-099] A FAILED, BLOCKED or never-delivered message SHALL leave its token live until it expires, so the user can request again; requests remain limited by Requirement 8.
9.11 [FR-ID-100] EXPIRED, used and retired tokens SHALL be deleted by a retention task in batches.

### Requirement 10: Security events, policy records and privacy

**User Story:** As the founder, I want a record of security events and of what each account accepted, without personal data leaking into logs.

#### Acceptance Criteria

10.1 [FR-ID-110] THE Identity Service SHALL record security events: sign-up, verification, verification refused, account removed as "not me", login success, login failure, logout (three kinds), reset requested, reset completed, password changed, throttle or protected mode triggered, session ended by a version mismatch. Each has the account identifier when known, the type, the time and the network key, and never a password, token, address or session identifier.
10.2 [FR-ID-111] SECURITY events SHALL be kept 90 days and the network key on them 7 days, both configurable and removed in bounded batches (D-11). The network key SHALL be treated as sensitive: no endpoint, log line or response exposes it or the events in Task 4, and access is limited to the application's database role and the operator. Retention SHALL be revisited before launch and the legal review.
10.3 [FR-ID-112] THE application logs SHALL contain no address, password, token or session identifier for these flows, shown by a log-capture test like `EmailLogLeakTest`, including on failures.
10.4 [FR-ID-113] THE personal data stored by Task 4 SHALL be: the normalized address, the password hash, state and timestamps, the policy records and the events above. No name, phone number, date of birth or government identification.
10.5 [FR-ID-114] THE Identity Service SHALL record, per account, separate and versioned records of: terms accepted, privacy notice acknowledged, and age eligibility confirmed, each with the document version and the time. The design SHALL leave room for a further record kind for consent that a law requires for a specific purpose, and SHALL NOT treat terms acceptance, privacy acknowledgement and legal consent as one thing.
10.6 [FR-ID-115] THE terms, privacy notice and eligibility wording that exist before legal review SHALL be marked as drafts in the interface and in configuration, and SHALL NOT be described as legally approved. The founder obtains the legal review.

### Requirement 11: Single-page application flows

**User Story:** As a visitor on a phone or a shared lab computer, I want clear, accessible screens that work with my password manager.

#### Acceptance Criteria

11.1 [FR-ID-120] THE SPA SHALL provide sign-up, login, "check your email", verification, forgot password, reset, change password, and an account-security screen with the three logout operations, each with loading and error states, and SHALL keep passwords and tokens out of local storage, session storage, cookies other than the session and CSRF cookies, and URL queries.
11.2 [FR-ID-121] PASSWORD fields SHALL allow paste and autofill, use the right `autocomplete` values for new and current passwords, show a code-point counter against the 15 to 128 rule, show passphrase guidance (a few unrelated words or a sentence is enough, a password manager is best), and show no composition rules.
11.3 [FR-ID-122] SCREENS SHALL be usable by keyboard, with labelled fields, errors announced to assistive technology, and sufficient contrast; they SHALL say "email verified", never "verified" alone (DEC-021); and SHALL never state or imply that an address does or does not have an account.
11.4 [FR-ID-123] THE verification and reset pages SHALL send no referrer, load no third-party resource, read the token from the fragment, remove it from the address bar at once, and perform no request until the user presses a button (2.1, 5.3).
11.5 [FR-ID-124] AFTER sign-up or a reset request the screen SHALL tell the user honestly that the message may not arrive if a limit or a provider problem applies, and how to ask again later, without revealing whether the address has an account.
11.6 [FR-ID-125] THE new routes SHALL stay within the bundle budgets or the change SHALL be reported (RISK-015). No password-strength library that adds hundreds of KiB SHALL be used.

### Requirement 12: Verification state and reusable authorization primitives

**User Story:** As a developer of later tasks, I want to require an email-verified account with one annotation, and I want unverified accounts denied by default.

#### Acceptance Criteria

12.1 [FR-ID-130] THE Identity Service SHALL expose the current account (identifier, state, email verified) to controllers and services as a single type, computed per request (7.4).
12.2 [FR-ID-131] AN authenticated endpoint SHALL require an email-verified account unless it is explicitly marked as allowed for unverified accounts. The unverified allow-list in Task 4 SHALL be exactly: read own account state, resend verification, log out (three kinds), change password. Any other private endpoint added later answers an unverified account with a standard error code `EMAIL_NOT_VERIFIED`.
12.3 [FR-ID-132] UNVERIFIED accounts SHALL be unable to publish projects, rate projects, submit public suggestions, initiate business connections, publish business requirements, or receive reputation-related privileges (D-05). Task 4 creates the primitive and tests it with a stand-in protected endpoint; the later tasks apply it to their features. Enforcement is always on the backend.
12.4 [FR-ID-133] A TEST SUPPORT helper SHALL let later tests create an account that is unverified, verified or disabled and authenticate as it, so those tasks can test authorization without reimplementing login.

### Requirement 13: Data model and compatibility

**User Story:** As the product owner, I want the account model to survive later features without a rewrite.

#### Acceptance Criteria

13.1 [FR-ID-140] THE account SHALL have a stable internal identifier that no public URL or API response exposes, a state (ACTIVE or DISABLED), an email-verified time, a credentials version, and a nullable password hash. It SHALL have no role and no capability column.
13.2 [FR-ID-141] DATA owned by an account (tokens, policy records, known networks, throttle rows) SHALL be removable with the account (cascade), and security events SHALL keep their rows while losing the account link, so account deletion and anonymized ratings (RISK-006) can be added later without changing the sign-in tables.
13.3 [FR-ID-142] THE session SHALL record the authentication method and time, so a second factor, a passkey, Google, GitHub or institutional sign-in can be added later without a new session design (D-13). Task 4 builds no identity-provider tables, no provider code and no speculative interfaces beyond 1.7.
13.4 [FR-ID-143] SCHEMA changes SHALL be new appended migrations, and the migration pin list of `PushedMigrationsTest` SHALL be extended in the same change.
13.5 [FR-ID-144] THE email layer SHALL receive only additive changes: a new message type for account security notices with its own counters, and the raised requester caps of 8.6. Existing Task 3 behavior and tests SHALL remain.

### Requirement 14: Performance, verification and operations

**User Story:** As the founder, I want evidence that these controls work and what they cost, not a claim.

#### Acceptance Criteria

14.1 [FR-ID-150] THE implementation report SHALL contain: cold and warm sign-up latency; cold and warm login latency; password hashing duration; maximum memory of concurrent hashing; database connection use during authentication; session read overhead (the per-request account read and the session load); session write overhead (the last-access update); behavior on a shared network; and behavior under abusive traffic. Ordinary authenticated requests SHALL be compared with the existing baseline.
14.2 [FR-ID-151] IF authentication needs its own latency budget, THE report SHALL justify it from the measurements. Security controls SHALL NOT be reduced to meet the general 300 ms API target, and the ordinary authenticated API budget SHALL remain 300 ms at p95.
14.3 [FR-ID-152] THE tests SHALL run on a real PostgreSQL and cover, at least: concurrent sign-up for one address; the pre-registration scenario (2.4) and the honest case; double and concurrent use of tokens; token expiry, retirement and the five-token cap; throttled enqueue leaves tokens alone; duplicate delivery; scanner replay; session fixation; CSRF; the three logout operations; reset ending all sessions; disabled account; login and reset race; absolute and idle expiry; anonymous requests creating no session; enumeration equality for sign-up, login, reset and resend (status, body, timing tolerance); spoofed forwarded headers; shared-network reference; distributed guessing against one account; throttle exactness under concurrent requests; the hashing permit limit; hashing without a held connection; rehash on parameter change; no secret in logs, `email_message`, job payloads or events; cookie attributes; deny by default; shared password fixtures; and the production configuration guard.
14.4 [FR-ID-153] AT least one test per email type (verification, already registered, reset, password changed) SHALL run through the Mailpit end-to-end path.
14.5 [FR-ID-154] THE production configuration guard SHALL refuse to start when: the session cookie is not Secure, the trusted proxy setting is missing or trusts everything, the token key or the network-key secret is missing or under 32 bytes, the hash parameters are below the minimum, registration is open with placeholder policies, or the CSRF protection is off.
14.6 [FR-ID-155] THE feature SHALL add only the dependencies named in the approved design, each covered by the dependency scan, and no new service. Dependencies are not installed before Gate 3.

### Requirement 15: Constraints that protect later tasks

**User Story:** As the founder, I want Task 4 not to create openings that later tasks must close.

#### Acceptance Criteria

15.1 [FR-ID-160] THE Identity Service SHALL NOT create an administrator or moderator capability. No endpoint, seed, property or SQL SHALL grant one, and a test SHALL assert there is none. Multi-factor authentication is required before any privileged capability exists (D-13).
15.2 [FR-ID-161] THE data model and the session SHALL let a second factor be added for chosen accounts later without changing sessions or password storage.
15.3 [FR-ID-162] THE documentation SHALL hand Task 14 this list: coordinated account creation, rating manipulation, artificial reputation inflation, reciprocal rating patterns, and several accounts controlled by one person; and the limits of email-based identity (one person can control many mailboxes; plus-addressing and provider aliases give many addresses to one mailbox; this task does not detect them). Device fingerprinting is not used without a separate privacy review.

## Review of the complete requirements

Contradictions, weaknesses and unnecessary complexity found while reconciling the decisions, and how each was handled.

| # | Finding | Handling |
|---|---|---|
| 1 | Auto-login after sign-up would reveal whether an address already had an account (enumeration) | No session at sign-up. 1.3 |
| 2 | "Same response for any address" conflicts with the email layer silently dropping a throttled verification email | Accepted and made visible: honest screen wording (11.5), a resend path, limits sized for shared networks (OPEN D-16). The response never depends on the address |
| 3 | Task 3 requester caps (20 verification and 10 reset emails per network key per hour) would silently starve a classroom behind one address | Raised through configuration, tested with the shared-network reference. 8.6, 13.5. This is a Task 3 provisional value, not a design change |
| 4 | Account-level progressive protection could let an attacker delay the real owner | Known-network exemption, no permanent lock, reset by email always works. 8.4, 8.5 |
| 5 | Storing only token hashes (my earlier draft) conflicts with an asynchronous queue that needs a usable link | Derived tokens; the queue carries only an identifier. Requirement 9. The earlier "store a hash" wording is withdrawn |
| 6 | Replacing older tokens on every request lets a throttled request destroy a good token, and email arrival order can invalidate the one the user holds | Coexistence up to 5, replace only after a queued message. 9.7, 9.8 |
| 7 | A verification link that verifies on open lets a scanner or a bystander change state, and lets a mailbox owner verify an account an attacker opened | Deliberate action, password required, "not me" action. 2.1 to 2.4 |
| 8 | Draft 3.2 rejected any password containing part of the email address | Replaced by exact-match comparison with candidates. 3.3 |
| 9 | With a 15-character minimum, a common-password list of short entries never matches | The bundled list holds only entries of 15 or more code points; the real coverage comes from the length rule, and the limits are documented. 3.4 |
| 10 | Session attributes holding a serialized security context go stale and deserialize arbitrary classes | Plain values only, authorities derived per request. 4.1, 7.3, 7.4 |
| 11 | A global throttle counter row would be a new serialization point | Not used; global protection is the hash permit limit and the Task 3 email caps. 8.9 |
| 12 | A hash permit limit that makes requests wait could tie up connections or threads | The wait is short and bounded, no connection is held, then a retry-later answer. 3.6 |
| 13 | Spring Security's built-in Argon2 defaults use 16 MiB, below the approved 19 MiB (checked in the source) | Parameters are set explicitly and guarded in production. 3.5, 14.5 |
| 14 | Spring Session extends the idle timeout by writing on requests and has no absolute lifetime | The absolute lifetime is enforced separately. 4.4 |
| Removed as unnecessary | Known-device cookies, a password-strength library, remember-me, per-account lock, CAPTCHA, an external breached-password call, a Redis cache, a global counter, speculative provider tables | Not in this task |

## Open items for the founder

| ID | Question | Recommendation |
|---|---|---|
| D-14 | **Pre-registration protection.** Keep login before verification (D-05) and require the account password at the verification step (2.2), or make sign-up passwordless: collect only the email, and let the mailbox owner choose the password on the verification page | Honor D-05: password at verification plus "not me" plus unverified expiry. The passwordless alternative removes the attack class, removes hashing from sign-up and is simpler, but makes D-05's login-before-verification meaningless. See the design for the full comparison. Typing a 15-character password again on a phone is the cost of the recommended option |
| D-15 | Size of the shared-network reference | 100 users per network key in 10 minutes. Confirm, or give the largest workshop you expect |
| D-16 | Email-layer changes: a new `ACCOUNT_NOTICE` message type (its own counters, so reset spam cannot starve the "password changed" notice) and raised provisional requester caps | Approve both; they are additive and covered by the Task 3 tests |
| D-17 | Delete an account that stays unverified for 30 days | Approve; configurable |
