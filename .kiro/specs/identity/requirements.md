# Requirements Document

Feature: identity (Task 4). **Gate 1, conditionally approved 2026-12-19 (DEC-025) and reconciled with founder corrections A to F and decisions D-14 to D-17.** Gate 2 is in [design.md](design.md), Gate 3 in [tasks.md](tasks.md) (presented for approval). Task 4 stays a three-gate task (DEC-003). **Nothing is implemented: no code, no migration, no dependency.**

Related decisions: DEC-003, DEC-004, DEC-016, DEC-017, DEC-018, DEC-020, DEC-021, DEC-023, DEC-024, DEC-025. Related risks: RISK-003, RISK-004, RISK-006, RISK-025, RISK-027, RISK-030, RISK-031, RISK-032.

**ID convention.** Criterion IDs from earlier revisions are unchanged. Criteria added in this revision take IDs from FR-ID-170 upward.

## Introduction

Task 4 gives BuildLoft accounts: sign-up, email verification, login and logout, password reset, password change, and the session that proves which account a request comes from. For later tasks it produces one reliable answer to "which account is this, is it active, is its email verified, and has the current holder accepted the policies?", and the server-side primitives that enforce it.

It is the first feature that sends email, built on the Task 3 email layer. Task 3 left two obligations: rate limit by network address before calling `EmailService.enqueue` (RISK-027), and answer identically whether or not an address has an account. DEC-023 adds a third: keep enqueue transactions short, because the soft global email cap depends on it.

### Actors

- **Visitor:** no session.
- **Account holder:** has an account; email verified or not; restricted or unrestricted.
- **Mailbox owner:** controls an email address. May or may not be the person who typed it into a sign-up form.
- **Attacker:** guesses passwords, enumerates accounts, pre-registers someone else's address, floods email, steals or forges sessions, creates many accounts.
- **Operator (founder):** needs security events without secrets.

### Scope

In scope: account creation; email verification with pre-registration protection; unverified account expiry with one warning; login, three logout operations and the session lifecycle; password reset with a recovery path that survives an ongoing attack; authenticated password change; password policy and storage; layered throttling; CSRF; security events; versioned policy records and their re-acceptance after pre-registration recovery; SPA screens; Spring Security with deny by default; the verification and policy state and the primitives later tasks use.

Out of scope: roles, capabilities, administrator and moderator accounts (MFA must exist first, D-13); profiles; email-address change; account deletion by the user; project drafts (see 15.4); social login; passkeys; multi-factor authentication; CAPTCHA (extension point only); identity verification (DEC-021); real email delivery; legal documents.

## Glossary

- **Account:** the login identity: normalized email, password hash, state, verification state, policy state. Not a profile.
- **Email verified:** the holder proved control of the mailbox. It never means identity verified (DEC-021).
- **Restricted:** signed in, but not email verified, or email verified with policy acceptance pending. Restricted accounts reach only the operations listed in 12.2.
- **Unrestricted:** email verified and no policy acceptance pending.
- **Credentials version:** a counter on the account that changes whenever the password changes. Sessions, tokens and recovery grants created under an older version are dead.
- **Token:** a single-use proof mailed to an address (verification or reset). See Requirement 9.
- **Recovery grant:** a short-lived, single-use, browser-bound permission created when a password reset succeeds. It lets that browser complete one login even while protected mode is active (8.14).
- **Network key:** a keyed hash of the client's trusted network address (IPv6 grouped by /64), used only for throttling and events.
- **Known network (for an account):** a network key from which that account logged in successfully within the last 7 days.
- **Protected mode (for an account):** the state in which failed logins against that account from many networks have passed a threshold; logins from unknown networks are refused unless a recovery grant is presented.
- **Email class:** the Task 3 message type that a request will produce: VERIFICATION, PASSWORD_RESET or ACCOUNT_NOTICE. Each has independent counters.
- **Shared-network acceptance scenario:** 100 genuine users behind one network key within 10 minutes, with the behavior model of 8.6. Mandatory.
- **Shared-network stress scenario:** 250 users with the same behavior model. Observational, not a capacity guarantee (8.12).

## Requirements

### Requirement 1: Sign-up

**User Story:** As a visitor, I want to create an account with my email and a password, so that I can use BuildLoft.

#### Acceptance Criteria

1.1 [FR-ID-001] WHEN a visitor submits a valid email address, an acceptable password, acceptance of the current terms version, acknowledgement of the current privacy notice version and the age-eligibility statement, THE Identity Service SHALL create an account in state ACTIVE with email not verified and an unverified deletion time of creation plus the configured expiry, store only a password hash, record the policy records of Requirement 10, and queue a verification email. The password SHALL be hashed before the database transaction opens, and the enqueue SHALL be the last call in that transaction that takes a lock or can wait.
1.2 [FR-ID-002] THE Identity Service SHALL treat addresses as case-insensitive for uniqueness, enforce uniqueness with a database constraint, and when two sign-ups for one address run at the same time create exactly one account; the loser SHALL follow the "already registered" path of 1.3.
1.3 [FR-ID-003] THE Identity Service SHALL give a sign-up for an address that already has an account (verified or not) the same status code, body and similar response time as a sign-up for a new address, SHALL perform the same password hashing for both, and SHALL NOT create a session in either case. For an existing address the email it receives SHALL say that an account exists and point to login and to password reset, SHALL contain no token, and SHALL be counted in the VERIFICATION email class like a new sign-up, so the throttling behavior is also the same.
1.4 [FR-ID-004] THE Identity Service SHALL validate input on the server (address syntax and length through the Task 3 address validator, the password rules of Requirement 3, a request body size limit, required policy fields) and answer invalid input with the standard error contract and no stack trace. Validation errors reveal nothing about existing accounts.
1.5 [FR-ID-005] THE sign-up endpoint SHALL answer with a generic "registration is closed" status while registration is closed. Registration SHALL default to closed in production, and SHALL open only when the terms, privacy notice and age statement are configured with approved (not placeholder) versions. THE application SHALL refuse to start in production with registration open and placeholder versions.
1.6 [FR-ID-006] THE minimum age SHALL be configuration (provisional 18, D-10). THE sign-up form SHALL ask for a statement of eligibility only. THE application SHALL NOT collect a date of birth, government identification or other personal data beyond Requirement 10.4.
1.7 [FR-ID-007] THE sign-up flow SHALL call an extension point (a challenge interface whose default accepts every request) before expensive work, so a risk-based challenge can be added later without changing the flow (D-09). No CAPTCHA is implemented and no device fingerprinting is used.
1.8 [FR-ID-184] WHEN a sign-up targets an address whose account is unverified and past its deletion time but not yet deleted, THE Identity Service SHALL delete that account under the rules of 2.11 in the same transaction and create the new account, so re-registration never waits for the cleanup run.

### Requirement 2: Email verification, pre-registration protection and unverified expiry

**User Story:** As a mailbox owner, I want to prove I control my address, and I want nobody who typed my address into a form to gain access to my verified account.

#### Acceptance Criteria

2.1 [FR-ID-010] THE verification link SHALL open an SPA page that changes no state. Reading the link, opening the page and any `GET` SHALL never mark an email verified, consume a token, delete an account or end a session. The token SHALL travel in the URL fragment, the page SHALL remove it from the address bar and history immediately after reading it, hold it only in memory, and send it in a `POST` body.
2.2 [FR-ID-011] TO complete verification, THE Identity Service SHALL require the email address and the correct account password, entered in a form shaped like a login form (so password managers and autofill can supply both) and submitted by an explicit button press (D-14, option C). A wrong address or password SHALL NOT consume the token, SHALL give the generic failure of 9.4 and SHALL count toward the throttles of Requirement 8. The user SHALL never be forced to type the password by hand when a password manager can supply it.
2.3 [FR-ID-012] THE verification page SHALL offer a separate "I did not create this account" action that needs only the token and an explicit button press. WHEN used, and while the account is still unverified, THE Identity Service SHALL delete the account under the rules of 2.11, record a security event, and let the mailbox owner register normally afterwards.
2.4 [FR-ID-013] **Pre-registration scenario.** GIVEN an attacker creates an unverified account for the victim's address with a password only the attacker knows, accepts the policies, and logs in (a restricted session exists), WHEN the mailbox owner opens the verification link, THEN: (a) the owner cannot verify the account without that password; (b) the account stays unverified and the attacker's session stays restricted; (c) if the owner uses "I did not create this account", the account, the attacker's password, policy records and session are all gone, and the attacker's next request is refused; (d) if the owner instead resets the password, the password is replaced, the email is marked verified, every session including the attacker's ends, the attacker's policy records are voided, and the owner must accept the policies and make the eligibility statement before the account becomes unrestricted (10.7); (e) at no point does the owner's action give the attacker a verified account or any authority; (f) the attacker cannot verify without the token. An automated integration test SHALL run each branch end to end, and a second test SHALL run the honest case (the registrant verifies with their own password and becomes email verified and unrestricted).
2.5 [FR-ID-014] A verification token SHALL work once. Submitting it twice, from two tabs or concurrently SHALL verify the account once, and SHALL answer every other attempt with the generic failure of 9.4.
2.6 [FR-ID-015] A resend of the verification email SHALL be limited per address and per network key under 8.16, SHALL answer identically whether or not the address has an unverified account, SHALL NOT change the deletion time, and SHALL NOT create a token when the email layer reports the request throttled, suppressed or a duplicate (9.7).
2.7 [FR-ID-016] THE Identity Service SHALL delete an account that is still unverified at its deletion time, which is fixed at creation as creation time plus a configured period (30 days, D-17). Resends, logins, password changes, reminders and policy acceptance SHALL NOT extend it.
2.8 [FR-ID-017] WHILE an account is restricted, THE Identity Service SHALL expose the fact to later features through the primitives of Requirement 12, and SHALL NOT decide what later features allow beyond Requirement 12.
2.9 [FR-ID-018] A scanner that fetches the link, follows it in a headless browser, or replays any `GET` SHALL cause no state change. A test SHALL replay the link and every token-bearing `GET` and show the account, tokens and sessions unchanged, and SHALL show that the state-changing endpoints need a `POST` with the CSRF header.
2.10 [FR-ID-170] THE Identity Service SHALL send exactly one expiry warning to an account that is still unverified a configured time before its deletion time (7 days). The warning SHALL be recorded on the account in the same transaction as its enqueue, so it is sent at most once per account even across retries, restarts and concurrent maintenance runs. It SHALL state the deletion date, contain a fresh verification link and the "I did not create this account" action (a token is created only if the message is QUEUED), carry no requester key, and be processed in bounded batches by the Task 3 maintenance thread. A throttled warning SHALL still be recorded as attempted and SHALL NOT be retried.
2.11 [FR-ID-171] THE deletion of an unverified account (by expiry, by "not me", or by 1.8) SHALL: select candidates with a row lock that skips rows locked by another transaction; recheck inside the transaction that the account is still unverified (and, for expiry, past its deletion time); delete every session of the account; delete its tokens, policy records, known networks and recovery grants; leave queued verification and warning emails to be suppressed at render (9.12); keep its security events with the account link removed and the network key handled under 10.2; and free the address for re-registration. A verification that commits first SHALL keep the account; a deletion that commits first SHALL make the verification fail generically. Tests SHALL run both orders.
2.12 [FR-ID-172] THE deletion date SHALL be shown on the "check your email" screen, in every verification and warning email, and in the restricted account experience, computed from the stored deletion time.

### Requirement 3: Password policy and storage

**User Story:** As an account holder, I want sensible rules that work with password managers, and I want my password stored safely.

#### Acceptance Criteria

3.1 [FR-ID-020] THE Identity Service SHALL require 15 to 128 characters (D-03), counted as Unicode code points after NFKC normalization, accept any Unicode text including spaces, not trim it, and apply no composition rules and no periodic change rule. The frontend and the backend SHALL use the same rule, the backend being authoritative, and both test suites SHALL pass the same shared fixture file of accepted and rejected examples (combining characters, emoji, full-width forms, long inputs).
3.2 [FR-ID-021] THE Identity Service SHALL reject a password containing an ASCII control character (U+0000 to U+001F, U+007F) or an invalid surrogate, and SHALL reject passwords longer than 128 code points before hashing.
3.3 [FR-ID-022] THE Identity Service SHALL compare the complete normalized, case-folded password with a set of weak, compromised and context-specific candidates and reject only an exact match. The candidates are: the bundled blocklist (3.4); the account's full email address, its local part and its domain; the service names; and generated predictable sequences (keyboard rows, ascending and descending digit and letter runs) of the allowed lengths. It SHALL NOT reject a password for merely containing part of the email address. It SHALL also reject a password that is one character repeated, or a unit of up to four characters repeated across the whole password. The message SHALL say the password is too easy to guess without revealing which rule matched.
3.4 [FR-ID-023] BEFORE a blocklist is bundled, its source, licence and maintained availability SHALL be verified and recorded with: coverage, entry count, filtering rule (entries of 15 to 128 code points after the same normalization), retrieval date, update policy, measured memory use, and known limitations. IF no candidate list has a licence that permits bundling, THE implementation SHALL stop and ask the founder before bundling any list. No password SHALL be sent to an external service; an external breached-password check needs the separate privacy and availability review.
3.5 [FR-ID-024] THE Identity Service SHALL hash passwords with Argon2id (D-02) at no less than 19 MiB of memory, 2 iterations and parallelism 1, with a unique random salt, the parameters stored with each hash and set by configuration, and SHALL rehash at login, outside any transaction, when the stored parameters are weaker than the configured ones. Parameters SHALL NOT be weakened to meet a latency target.
3.6 [FR-ID-025] THE Identity Service SHALL bound password hashing with three configured values chosen from the benchmark of 3.8: a number of hashes that may run at once, a number of requests that may wait for a permit, and a maximum wait. A request that finds the waiting queue full SHALL be refused at once, and a request that does not get a permit in time SHALL be refused, both with a retry-later status. No database connection and no transaction SHALL be held while a request hashes or waits. Requests that do not hash SHALL keep their normal latency during a hashing burst (measured in 3.8 and 8.12).
3.7 [FR-ID-026] THE application SHALL never write a password, its normalized form or its hash to a log, an error message, a security event, a cache or a response, and SHALL refuse to start in production with Argon2id parameters below the minimum.
3.8 [FR-ID-027] BEFORE the limits of 3.6 are fixed, THE implementation SHALL benchmark hashing on the baseline machine at 1, 2, 4 and 8 concurrent hashes, cold and warm separately, and report: CPU use, JVM heap and process memory, additional memory per concurrent hash, hash duration and authentication latency percentiles, database connections in use, latency of unrelated API requests during the burst, and behavior when the limit is reached. The chosen values and the evidence SHALL be recorded.

### Requirement 4: Login, logout and session lifecycle

**User Story:** As an account holder, I want to sign in and out, and I want my session to end when it should.

#### Acceptance Criteria

4.1 [FR-ID-030] WHEN a visitor submits a correct email and password, THE Identity Service SHALL create a new session identifier (never reusing one that existed before login) and set it in an HttpOnly cookie. The session SHALL hold only the account identifier, the credentials version, the creation time, the authentication time and the authentication method, as plain values.
4.2 [FR-ID-031] THE Identity Service SHALL answer a wrong password, an unknown address, a disabled account and an unverified account past its deletion time with the same status and message, and SHALL do the same hashing work in every case (a dummy hash where there is no usable hash), so neither the response nor its time reveals which case occurred. A timing test with a stated tolerance SHALL verify this.
4.3 [FR-ID-032] THE session cookie SHALL be HttpOnly, Secure outside local development, SameSite=Lax or stricter, with path `/` and no Domain attribute (DEC-017), and in production SHALL carry the `__Host-` prefix.
4.4 [FR-ID-033] THE session SHALL end after 2 hours without activity and 14 days after creation (D-06), both configurable. Continued activity SHALL NOT extend the absolute lifetime. There is no remember-me.
4.5 [FR-ID-034] THE Identity Service SHALL provide three distinct operations: **log out this session** (ends only the current session); **log out all other sessions** (ends every session of the account except the current one); **log out everywhere** (ends every session including the current one). A password reset ends every session; a password change ends every other session. All take effect on the next request.
4.6 [FR-ID-035] THE application SHALL deny every endpoint that is not explicitly declared public, and a test SHALL fail when an endpoint exists without a declared access rule (deny by default).
4.7 [FR-ID-036] A login by an account that is not email verified, and not past its deletion time, SHALL succeed, and the session SHALL be restricted by Requirement 12.
4.8 [FR-ID-037] A disabled account SHALL lose authenticated access on its next request, including requests that were already authenticated, and SHALL NOT be re-enabled by a password reset or a verification.
4.9 [FR-ID-038] Authentication failures on API routes SHALL answer with the standard JSON error contract (401 or 403), never a redirect or an HTML page.

### Requirement 5: Password reset

**User Story:** As an account holder who forgot my password, I want to reset it by email and then sign in, even while someone is attacking my account.

#### Acceptance Criteria

5.1 [FR-ID-040] WHEN a reset is requested, THE Identity Service SHALL give the same response and similar time whether or not the address has an account, SHALL send a reset email only for an active account that is not past its deletion time, and SHALL treat other accounts like unknown ones. Reset requests SHALL NOT be refused by protected mode.
5.2 [FR-ID-041] THE reset token SHALL follow Requirement 9 and expire after a configured time (provisional 30 minutes) counted from issue.
5.3 [FR-ID-042] THE reset page SHALL change no state until the user enters a new password and presses a button; the new password SHALL follow Requirement 3.
5.4 [FR-ID-043] WHEN a reset succeeds, THE Identity Service SHALL in one short transaction: set the new hash; increase the credentials version; end every session of the account; retire every outstanding token of both purposes (all were issued under the previous version, 9.9); delete the account's known networks; mark the email verified if it was not; if the account was not email verified before this reset, void its policy records and set policy acceptance pending (10.7); create a recovery grant (8.14); and record a security event. It SHALL NOT sign the user in.
5.5 [FR-ID-044] AFTER a successful reset or change THE Identity Service SHALL queue an ACCOUNT_NOTICE security notification (D-12) inside a savepoint of the same transaction, so that a failure to queue it rolls back only the notice and never the password change. The notice SHALL name the event and the time, tell the account holder what to do if it was not them, and contain no password and no reusable secret.
5.6 [FR-ID-045] A reset request SHALL be limited under 8.16 and SHALL never reveal whether the address exists, including through the email layer limits.

### Requirement 6: Authenticated password change

**User Story:** As a signed-in account holder, I want to change my password safely.

#### Acceptance Criteria

6.1 [FR-ID-050] THE Identity Service SHALL provide a password change that requires a valid session, the current password and a new password under Requirement 3. It SHALL NOT accept a session alone. It is available to restricted accounts.
6.2 [FR-ID-051] ON success it SHALL, in one transaction that first checks the credentials version is still the one the current password was verified against: increase the credentials version, end every other session, retire every outstanding token of both purposes, rotate the current session identifier and move it to the new version, queue the notice of 5.5, and record a security event. The current client remains signed in.
6.3 [FR-ID-052] THE operation SHALL be throttled per account and network key, and its password hashes SHALL obey 3.6.
6.4 [FR-ID-053] Changing the email address is out of scope. It is deferred to the task that introduces account settings, with its own requirements, and the data model SHALL not prevent it.

### Requirement 7: Sessions, CSRF and account state

**User Story:** As an account holder, I want other websites unable to act as me, and I want a stolen or outdated session to stop working at once.

#### Acceptance Criteria

7.1 [FR-ID-060] THE application SHALL protect every state-changing request, including sign-up and login before any session exists, with CSRF protection suitable for a same-origin single-page application: a token readable by the SPA and returned in a request header. A request without a valid token SHALL fail with the standard error contract.
7.2 [FR-ID-061] ANONYMOUS requests SHALL NOT create a session row. A test SHALL send many anonymous requests, including failed logins and rejected requests, and find no new session row.
7.3 [FR-ID-062] SESSIONS SHALL live in PostgreSQL through Spring Session JDBC (D-01), with the schema created by an appended Flyway migration, not by automatic initialization. Session attributes SHALL be plain values, never a serialized security context.
7.4 [FR-ID-063] ON every authenticated request THE Identity Service SHALL read the account row by identifier and derive the account state, email verification, policy state and authorities from it, not from the session. A session whose credentials version differs from the account's, whose account is disabled, missing, or unverified past its deletion time SHALL be ended and refused. The overhead SHALL be measured (14.1).
7.5 [FR-ID-064] A login and a password reset that run at the same moment SHALL leave no usable session created under the old credentials version. A concurrency test SHALL run this race repeatedly.
7.6 [FR-ID-065] EXPIRED sessions SHALL be removed by a bounded retention task through the Task 3 job maintenance, with Spring Session's own scheduled cleanup disabled. Expired sessions are already refused on read, so the cleanup interval affects storage only.
7.7 [FR-ID-066] RESPONSES SHALL carry security headers (content security policy, frame protection, no content-type sniffing, a no-referrer policy), responses of the authentication API SHALL not be cacheable, and the health endpoint SHALL stay reachable without a session.
7.8 [FR-ID-067] THE application SHALL assume one origin for the SPA and the API, configure no cross-origin access, and refuse to start in production with the session cookie not Secure.

### Requirement 8: Throttling, abuse resistance and recovery

**User Story:** As the founder, I want guessing, enumeration and flooding to be slow and visible, without locking real users out, and without punishing a whole college for one person's behavior.

#### Acceptance Criteria

8.1 [FR-ID-070] THE Identity Service SHALL apply layered controls to sign-up, login, verification, verification resend, reset request, reset completion and password change: (a) ceilings per network key; (b) a failure limit per account and network key together; (c) protected mode per account (8.4); (d) global resource protection through 3.6 and the Task 3 email caps. It SHALL NOT lock an account permanently because of failed attempts.
8.2 [FR-ID-071] EVERY endpoint limit SHALL be checked before password hashing and before any call to `EmailService.enqueue`. Password hashing SHALL finish before the transaction opens, the enqueue SHALL be the last call in the transaction that takes a lock or can wait, and only short single-row statements (storing the token row, retiring an old token, recording an event) MAY follow it (DEC-023).
8.3 [FR-ID-072] A limit SHALL be enforced by refusing the request with a retry-later status and a retry-after value. It SHALL NOT be enforced by sleeping a request thread, and no database connection SHALL be held while a request waits.
8.4 [FR-ID-073] WHEN failed logins for one account key, counted over all networks, pass a threshold, THE Identity Service SHALL enter protected mode for that account: attempts from networks that are not known networks of that account SHALL be refused unless they present a valid recovery grant (8.14), and attempts from its known networks SHALL continue under the per-pair limit. The account key SHALL be a keyed hash of the normalized address and SHALL be counted for unknown addresses exactly as for known ones, so the behavior reveals nothing about which accounts exist. Protected mode ends when the failure window expires.
8.5 [FR-ID-074] A test SHALL simulate guessing against one account from many network keys and show that, after the threshold, the number of password verifications performed for that account stays below a stated bound, and that the owner can still log in from a known network.
8.6 [FR-ID-075] **Shared-network acceptance scenario (mandatory, D-15).** 100 genuine users behind one network key within 10 minutes, under the default thresholds, with this behavior model: every user signs up once; 10 % first submit a mistyped but valid address and sign up again; 5 % submit a rejected password first; 20 % request one resend; every user verifies (10 % with one wrong password first); every user logs in (15 % with one wrong password first); 5 % request a password reset and complete it; requests are spread randomly over the 10 minutes with bursts of 20 within one minute. No action of a genuine user SHALL be refused by a throttle or by the email layer, and the test SHALL report: registration success, verification enqueue success, verification completion, login success, legitimate rejections, hashing resource use, database connection use, queue depth and processing delay, and response-time percentiles. A second test SHALL show the same network key still cannot exceed its documented ceilings.
8.7 [FR-ID-076] THE Identity Service SHALL derive the network key from the client address as seen by the server after trusted-proxy handling (D-08): forwarded headers SHALL be honored only from explicitly configured proxy addresses (one hop) and ignored otherwise, IPv6 addresses SHALL be grouped by their /64 prefix, and the key SHALL be a keyed hash. Tests SHALL cover a real client address, IPv4, IPv6, a spoofed forwarded header from an untrusted client, a trusted proxy, and a misconfigured proxy setting.
8.8 [FR-ID-077] THE production deployment assumption SHALL be Internet to Caddy to Spring Boot with the backend not reachable from the internet. THE application SHALL refuse to start in production without a configured trusted-proxy setting, or with a setting that trusts every address. If a CDN, load balancer or another proxy is introduced, the trust configuration SHALL be reviewed first.
8.9 [FR-ID-078] THE throttle counters SHALL be stored in PostgreSQL with atomic conditional updates, SHALL be exact per key under concurrent requests, bounded in size and retention, and SHALL NOT use a single counter row shared by all requests. Redis and other new services are not used.
8.10 [FR-ID-079] THE default thresholds SHALL be configuration and SHALL be documented with the measurement or the reasoning that supports them, and revised from the measurements of 8.6, 8.12 and 3.8.
8.11 [FR-ID-080] THE documentation SHALL state that email-based identity is a weak barrier against mass account creation, and the hand-off list to Task 14 (15.3).
8.12 [FR-ID-173] **Shared-network stress scenario (observational, D-15).** 250 users behind one network key with the behavior model of 8.6 SHALL be run and its results reported with the same measures, plus where and how service degrades (which limit is reached first, refusal rates, latency of unrelated requests). It establishes capacity and bottlenecks and is not a capacity guarantee; its success rate has no pass threshold. Invariants SHALL still hold and be asserted: no server error other than the documented retry-later answers, no deadlock, no request holding a connection while hashing or waiting, no security control bypassed, unrelated API requests within the 300 ms p95 budget. Thresholds SHALL NOT be weakened to make this scenario succeed.
8.13 [FR-ID-174] A ceiling of L per window of length w SHALL admit at most L requests in any interval of length w (not only within each fixed window). Ceilings that guard email classes SHALL count admitted requests only, so a refused flood does not extend its own penalty; failure limits SHALL count failures. A property test SHALL check the bound with random arrival times, including bursts at window boundaries.
8.14 [FR-ID-175] **Recovery grant.** A successful password reset SHALL set a recovery grant in the browser that completed it: an HttpOnly, Secure, SameSite=Strict cookie with path `/` holding a random value of at least 256 bits, stored only as a hash, bound to the account and the new credentials version, valid for 15 minutes (configurable) and for one successful login. A login that presents a valid grant for the account it names SHALL NOT be refused by protected mode; it SHALL still obey the network ceilings and the per-pair failure limit; three failed attempts with one grant SHALL burn it. A later reset or password change SHALL invalidate it. The grant SHALL grant nothing else.
8.15 [FR-ID-176] **Recovery sequence.** Integration tests SHALL run, end to end on a real database: protected mode active before and during a reset; the reset requested and completed from a network that is not known to the account; a successful login immediately after the reset from the resetting browser, both from the same network key and from a different one; distributed failed logins continuing throughout and after recovery; every previous session refused; the previous password refused; a second browser without the grant on an unknown network still refused while protected mode lasts; and the network where the recovery login succeeded becoming known. Documentation SHALL describe recovery exactly as tested and SHALL NOT claim that a reset always restores access from every network.
8.16 [FR-ID-177] **Email allowances.** Requests SHALL map to email classes as follows: sign-up (new and existing address), verification resend and the expiry warning to VERIFICATION; reset request to PASSWORD_RESET; password-changed and password-reset notices to ACCOUNT_NOTICE. For each class: (a) the endpoint ceiling per network key, counted over every endpoint that produces that class, SHALL be at most 80 % of the email requester cap for that class; (b) the per-address endpoint ceilings, summed over every user-triggered producer of that class, SHALL be lower than the email per-recipient cap by at least the number of system-generated messages of that class in the same hour (one, for the expiry warning); (c) ACCOUNT_NOTICE SHALL carry no requester key, so only its per-recipient and global caps apply. The application SHALL refuse to start when configuration breaks (a) or (b). A test SHALL show that exhausting one class leaves the others usable for the same address and network.

### Requirement 9: Token protection and the email queue

**User Story:** As the founder, I want verification and reset secrets that survive a database leak, a log leak, a crashed worker and a delayed email.

#### Acceptance Criteria

9.1 [FR-ID-090] NO usable authentication secret SHALL appear in the `email_message` row, a job payload, a dead job, a log line, an exception message, a security event or a metric tag. The email layer SHALL carry only a non-secret token identifier, and the link SHALL be computed from that identifier and a server key at the moment the email is rendered for sending.
9.2 [FR-ID-091] A TOKEN SHALL consist of a 128-bit random identifier from a secure random source and an HMAC-SHA256 over the purpose, the identifier and the account identifier, encoded for a URL. The database SHALL store the identifier, account, purpose, key identifier, credentials version at issue, times and state, and SHALL NOT store the token or any value from which it can be built without the server key.
9.3 [FR-ID-092] THE server keys SHALL be configuration values of at least 32 bytes each from the environment or a secret store, each with a key identifier, never in the repository, logs or fixtures. A database copy alone SHALL NOT allow anyone to build a valid token. The design SHALL state what an attacker gains from a leaked key and from a leaked database separately.
9.4 [FR-ID-093] WHEN a token is presented, THE Identity Service SHALL check the MAC in constant time with a standard-library comparison, then atomically mark it used only if it is unused, not retired, not expired, its key is not revoked and its account and credentials version still match, and SHALL answer every failure with the same generic response and similar time.
9.5 [FR-ID-094] THE token lifecycle SHALL be documented from issue to cleanup: issue, queue, render, deliver (once or repeatedly), use, expire or retire, delete, including key rotation and revocation.
9.6 [FR-ID-095] DUPLICATE or repeated delivery of one message (a retry or a worker recovery) SHALL carry the same link, and a second use of a single-use token SHALL fail, so redelivery cannot produce an additional authentication privilege. A test SHALL run the Task 3 duplicate-delivery case.
9.7 [FR-ID-096] AN existing usable token SHALL NOT be invalidated by a request that does not result in a queued email. THE Identity Service SHALL create and store a new token only when the email layer reports the message QUEUED, in the same transaction; a THROTTLED, SUPPRESSED or DUPLICATE outcome SHALL leave existing tokens untouched and create none.
9.8 [FR-ID-097] **Issuance.** Issuing a token SHALL never retire a token of the other purpose. Up to 5 live tokens per account and purpose MAY exist; issuing a sixth SHALL retire the oldest live token of the same purpose, only after its own message was queued. Email arrival order SHALL NOT matter: any live token works.
9.9 [FR-ID-098] **Use and credential changes.** Using a verification token SHALL retire every other verification token of the account and leave reset tokens unchanged. Using a reset token, and a password change, SHALL retire every outstanding token of both purposes, because they were issued under the previous credentials version. A concurrent verification and reset SHALL both take the account row lock first, and: if the verification commits first, the account is email verified and the reset still succeeds (its token was issued under the unchanged version); if the reset commits first, the verification fails generically and the account is already email verified by the reset. Each check of a password done before the lock SHALL be confirmed inside the transaction by an unchanged credentials version. Tests SHALL force both orders deterministically, and also cover two concurrent uses of one token and two concurrent resets.
9.10 [FR-ID-099] A FAILED, BLOCKED or never-delivered message SHALL leave its token live until it expires, so the user can request again; requests remain limited by Requirement 8.
9.11 [FR-ID-100] EXPIRED, used and retired tokens SHALL be deleted by a retention task in batches.
9.12 [FR-ID-178] **Render-time check.** WHEN a verification, warning or reset email is rendered for sending, the link SHALL be built only if the token is live, its key is present and not revoked, the account exists, is active and not past its deletion time, and the credentials version matches. Otherwise the message SHALL be finished SUPPRESSED without contacting the provider (an additive change to the Task 3 send handler). Validity SHALL be decided at use against the stored row; a delayed delivery SHALL never extend it, because the expiry is fixed at issue.
9.13 [FR-ID-179] **Key rotation and revocation.** The current key SHALL sign new tokens; older keys SHALL remain available for verifying until every token they signed has expired; pending, retried and duplicate messages SHALL render with the key recorded on the token row, so every delivery of one message carries the same link; a key listed as revoked SHALL make every token it signed fail at use and be suppressed at render, and the operator procedure for a compromised key SHALL be documented; a token referencing an unknown key SHALL fail generically without an exception reaching the client; in production the application SHALL refuse to start when the current key is missing, shorter than 32 bytes, or not in the key set; outside production a missing key SHALL be replaced by a random one created at startup, with a warning. Only standard-library and framework primitives SHALL be used.
9.14 [FR-ID-180] Tests SHALL deliver a queued message late after its token expired, after it was retired, after its account was deleted, after its key was revoked, and after its key was removed, and show in each case that no usable link is sent or that the link fails at use.

### Requirement 10: Security events, policy records and privacy

**User Story:** As the founder, I want a record of security events and of what each account holder accepted, without personal data leaking into logs.

#### Acceptance Criteria

10.1 [FR-ID-110] THE Identity Service SHALL record security events: sign-up, verification, verification refused, account removed (not me, expiry, re-registration), expiry warning sent, login success, login failure, recovery login, logout (three kinds), reset requested, reset completed, password changed, policy records voided, policies accepted, throttle or protected mode triggered, session ended by a version mismatch. Each has the account identifier when known, the type, the time and the network key, and never a password, token, address or session identifier.
10.2 [FR-ID-111] SECURITY events SHALL be kept 90 days and the network key on them 7 days, both configurable and removed in bounded batches (D-11). The network key SHALL be treated as sensitive: no endpoint, log line or response exposes it or the events in Task 4, and access is limited to the application's database role and the operator. Retention SHALL be revisited before launch and the legal review.
10.3 [FR-ID-112] THE application logs SHALL contain no address, password, token or session identifier for these flows, shown by a log-capture test like `EmailLogLeakTest`, including on failures.
10.4 [FR-ID-113] THE personal data stored by Task 4 SHALL be: the normalized address and its delivery form (the same address with the local-part casing accepted at registration, DEC-027), the password hash, state and timestamps, the policy records and the events above. No name, phone number, date of birth or government identification.
10.5 [FR-ID-114] THE Identity Service SHALL record, per account, separate and versioned records of: terms accepted, privacy notice acknowledged, and age eligibility confirmed, each with the document version and the time. The design SHALL leave room for a further record kind for consent that a law requires for a specific purpose, and SHALL NOT treat terms acceptance, privacy acknowledgement and legal consent as one thing.
10.6 [FR-ID-115] THE terms, privacy notice and eligibility wording that exist before legal review SHALL be marked as drafts in the interface and in configuration, and SHALL NOT be described as legally approved. The founder obtains the legal review.
10.7 [FR-ID-181] **Policy acceptance after pre-registration recovery.** WHEN an account that was not email verified becomes email verified through a password reset, THE Identity Service SHALL void (delete) its existing policy records, record that in a security event, and set policy acceptance pending. While pending, the account SHALL be restricted (12.2) until the signed-in holder accepts the current terms, acknowledges the current privacy notice and makes the eligibility statement. Control of a mailbox SHALL NOT be treated as evidence of age or of policy acceptance. Verification with the account password (2.2) SHALL keep the sign-up records, because the same password holder made them; a reset of an account that was already email verified SHALL keep them.

### Requirement 11: Single-page application flows

**User Story:** As a visitor on a phone or a shared lab computer, I want clear, accessible screens that work with my password manager.

#### Acceptance Criteria

11.1 [FR-ID-120] THE SPA SHALL provide sign-up, login, "check your email", verification, forgot password, reset, policy acceptance, change password, and an account-security screen with the three logout operations, each with loading and error states, and SHALL keep passwords and tokens out of local storage, session storage, cookies other than the session, CSRF and recovery cookies, and URL queries.
11.2 [FR-ID-121] PASSWORD fields SHALL allow paste and autofill, pair with an email field marked `autocomplete="username"`, use `autocomplete="new-password"` or `"current-password"` correctly (the verification form is a current-password form), offer an accessible show-password control (a labelled button that reports its state to assistive technology and never sends or stores the password), show a code-point counter against the 15 to 128 rule, show passphrase guidance (a few unrelated words or a sentence is enough, a password manager is best), and show no composition rules.
11.3 [FR-ID-122] SCREENS SHALL be usable by keyboard, with labelled fields, errors announced to assistive technology, and sufficient contrast; they SHALL say "email verified", never "verified" alone (DEC-021); and SHALL never state or imply that an address does or does not have an account.
11.4 [FR-ID-123] THE verification and reset pages SHALL send no referrer, load no third-party resource, read the token from the fragment, remove it from the address bar and history at once, and perform no request until the user presses a button (2.1, 5.3).
11.5 [FR-ID-124] AFTER sign-up or a reset request the screen SHALL tell the user honestly that the message may not arrive if a limit or a provider problem applies, and how to ask again later, without revealing whether the address has an account.
11.6 [FR-ID-125] THE new routes SHALL stay within the bundle budgets or the change SHALL be reported (RISK-015). No password-strength library that adds hundreds of KiB SHALL be used.
11.7 [FR-ID-182] THE restricted experience SHALL show why the account is restricted (email not verified, or policy acceptance pending), what the user can do, and, while unverified, the deletion date (2.12).

### Requirement 12: Verification state and reusable authorization primitives

**User Story:** As a developer of later tasks, I want to require an unrestricted account with one annotation, and I want restricted accounts denied by default.

#### Acceptance Criteria

12.1 [FR-ID-130] THE Identity Service SHALL expose the current account (identifier, state, email verified, policy acceptance pending, deletion time while unverified) to controllers and services as a single type, computed per request (7.4).
12.2 [FR-ID-131] AN authenticated endpoint SHALL require an unrestricted account unless it is explicitly marked as allowed for restricted accounts. The restricted allow-list in Task 4 SHALL be exactly: read own account state, resend verification, accept policies, log out (three kinds), change password. Any other private endpoint answers a restricted account with the standard error code `EMAIL_NOT_VERIFIED` or `POLICY_ACCEPTANCE_REQUIRED`.
12.3 [FR-ID-132] RESTRICTED accounts SHALL be unable to publish projects, rate projects, submit public suggestions, initiate business connections, publish business requirements, or receive reputation-related privileges (D-05). Task 4 creates the primitive and tests it with a stand-in protected endpoint in test code; the later tasks apply it to their features. Enforcement is always on the backend.
12.4 [FR-ID-133] A TEST SUPPORT helper SHALL let later tests create an account that is unverified, verified, policy-pending or disabled and authenticate as it, so those tasks can test authorization without reimplementing login.

### Requirement 13: Data model and compatibility

**User Story:** As the product owner, I want the account model to survive later features without a rewrite.

#### Acceptance Criteria

13.1 [FR-ID-140] THE account SHALL have a stable internal identifier that no public URL or API response exposes, a state (ACTIVE or DISABLED), an email-verified time, an unverified deletion time, an expiry-warning time, a policy-acceptance-pending flag, a credentials version, and a nullable password hash. It SHALL have no role and no capability column.
13.2 [FR-ID-141] DATA owned by an account (tokens, policy records, known networks, recovery grants) SHALL be removable with the account (cascade), and security events SHALL keep their rows while losing the account link, so account deletion and anonymized ratings (RISK-006) can be added later without changing the sign-in tables.
13.3 [FR-ID-142] THE session SHALL record the authentication method and time, so a second factor, a passkey, Google, GitHub or institutional sign-in can be added later without a new session design (D-13). Task 4 builds no identity-provider tables, no provider code and no speculative interfaces beyond 1.7.
13.4 [FR-ID-143] SCHEMA changes SHALL be new appended migrations; no pushed migration SHALL be edited; the pin list of `PushedMigrationsTest` SHALL be extended in the same change that first pushes each migration; a migration SHALL be pushed only together with the code and tests that use it.
13.5 [FR-ID-144] THE email layer SHALL receive only additive changes: the ACCOUNT_NOTICE message type with its own counters (and a new migration replacing the message-type check constraint), the render-time suppression signal of 9.12, a fragment option on the link helper, and configuration values for the caps of 8.16. Existing Task 3 behavior and tests SHALL remain.

### Requirement 14: Performance, verification and operations

**User Story:** As the founder, I want evidence that these controls work and what they cost, not a claim.

#### Acceptance Criteria

14.1 [FR-ID-150] THE implementation report SHALL contain: cold and warm sign-up latency; cold and warm login latency; password hashing duration; maximum memory of concurrent hashing; database connection use during authentication; session read overhead (the per-request account read and the session load); session write overhead (the last-access update); the shared-network acceptance and stress results (8.6, 8.12); behavior under abusive traffic (distributed guessing, a sign-up flood, a reset flood); and the hashing benchmark (3.8). Ordinary authenticated requests SHALL be compared with the existing baseline.
14.2 [FR-ID-151] IF authentication needs its own latency budget, THE report SHALL justify it from the measurements. Security controls SHALL NOT be reduced to meet the general 300 ms API target, and the ordinary authenticated API budget SHALL remain 300 ms at p95.
14.3 [FR-ID-152] THE tests SHALL run on a real PostgreSQL and cover every criterion that names a test in this document, and at least: concurrent sign-up; the pre-registration branches and the honest case; policy re-acceptance after recovery; double and concurrent token use; both orders of verification and reset; token expiry, retirement and the five-token cap; throttled enqueue leaving tokens alone; duplicate and delayed delivery; key rotation and revocation; scanner replay; session fixation; CSRF; the three logouts; reset ending all sessions; disabled account; login and reset race; idle and absolute expiry; anonymous requests creating no session; unverified expiry and its warning; enumeration equality for sign-up, login, reset and resend; trusted and spoofed forwarded headers; the recovery sequence; distributed guessing; the two-window bound; email class isolation; throttle exactness under concurrent requests; the hashing limits; hashing without a held connection; rehash; no secret at rest or in logs; cookie attributes; deny by default; shared password fixtures; and the production configuration guard.
14.4 [FR-ID-153] AT least one test per email (verification, already registered, expiry warning, reset, password changed) SHALL run through the Mailpit end-to-end path, and the critical browser flows (sign-up to verification, login, reset to recovery login) SHALL be covered by Playwright tests (testing rules).
14.5 [FR-ID-154] THE production configuration guard SHALL refuse to start when: the session cookie is not Secure, the trusted proxy setting is missing or trusts everything, a token key or the network-key secret is missing or under 32 bytes, the current token key is not in the key set, the hash parameters are below the minimum, registration is open with placeholder policies, the email allowances break 8.16, or CSRF protection is off.
14.6 [FR-ID-155] THE feature SHALL add only the dependencies named in the approved design, each covered by the dependency scan, and no new service. Dependencies are added in the task that first needs them.

### Requirement 15: Constraints that protect later tasks

**User Story:** As the founder, I want Task 4 not to create openings that later tasks must close.

#### Acceptance Criteria

15.1 [FR-ID-160] THE Identity Service SHALL NOT create an administrator or moderator capability. No endpoint, seed, property or SQL SHALL grant one, and a test SHALL assert there is none. Multi-factor authentication is required before any privileged capability exists (D-13).
15.2 [FR-ID-161] THE data model and the session SHALL let a second factor be added for chosen accounts later without changing sessions or password storage.
15.3 [FR-ID-162] THE documentation SHALL hand Task 14 this list: coordinated account creation, rating manipulation, artificial reputation inflation, reciprocal rating patterns, and several accounts controlled by one person; and the limits of email-based identity (one person can control many mailboxes; plus-addressing and provider aliases give many addresses to one mailbox; this task does not detect them). Device fingerprinting is not used without a separate privacy review.
15.4 [FR-ID-183] **Future dependency (D-17).** IF a later task lets restricted or unverified accounts create private project drafts, THEN before that capability is released it SHALL show clear data-loss warnings tied to the deletion date and define a draft retention policy; the unverified deletion of 2.11 SHALL be extended to those drafts. Task 4 implements no draft functionality.

## Review of the complete requirements

Contradictions, weaknesses and unnecessary complexity found while reconciling, and how each was handled.

| # | Finding | Handling |
|---|---|---|
| 1 | Auto-login after sign-up would reveal whether an address already had an account | No session at sign-up (1.3) |
| 2 | The "already registered" email in a different email class than a new sign-up would make throttling behave differently for existing addresses | Both are VERIFICATION (1.3, 8.16) |
| 3 | Reset endpoint ceiling and reset requester cap were both 60 per hour. With fixed hourly windows an endpoint can admit up to twice its ceiling in one sliding hour (60 at the end of one window, 60 at the start of the next), so equal values would let the email layer silently drop resets | Two-window rule bounds every sliding interval (8.13); endpoint ceilings at most 80 % of the requester cap (8.16a). Reset: endpoint 60, requester cap raised to 75 provisionally. The same flaw existed for verification (endpoint 150 against cap 200, up to 300 per sliding hour); endpoint set to 160 under the new rule |
| 4 | Sign-up, resend and the expiry warning share VERIFICATION per-recipient counters | Intentional (one purpose, protects the mailbox owner). Per-address sub-limits sum below the per-recipient cap with room for the warning (8.16b). Residual: an attacker can use up one address's VERIFICATION allowance for an hour; it cannot touch PASSWORD_RESET or ACCOUNT_NOTICE |
| 5 | A notice that carried the requester key could be starved by a reset flood from the same network | ACCOUNT_NOTICE carries no requester key (8.16c) |
| 6 | Earlier wording: a reset "retires every other token" (5.4) against "a reset and a verification do not affect each other's tokens" (9.9) | Split into issuance (never touches the other purpose) and use or credential change (retires by credentials version) (9.8, 9.9) |
| 7 | Deleting known networks at reset plus protected mode could lock the owner out right after recovery | Recovery grant (8.14), tested recovery sequence (8.15), honest wording |
| 8 | An attacker's policy acceptance survived a mailbox owner's recovery | Voided and re-accepted (10.7) |
| 9 | A password verified outside a transaction can be stale by the time the transaction runs | Credentials version recheck inside the transaction (6.2, 9.9) |
| 10 | Waiting for a hash permit on request threads could starve unrelated users | Bounded waiting queue, immediate refusal beyond it, measured impact (3.6, 3.8) |
| 11 | A delayed email for a deleted account or a retired token would still be sent | Render-time suppression (9.12) |
| 12 | The deletion clock could be extended by resends | Fixed at creation (2.7) |
| 13 | Re-registration over an expired account would wait for cleanup | Inline deletion (1.8) |
| 14 | A short common-password list never matches under a 15-character minimum | List limited to long entries plus generated sequences; licence verified before bundling (3.3, 3.4) |
| Removed as unnecessary | Known-device cookies, a password-strength library, remember-me, per-account lock, CAPTCHA, an external breached-password call, Redis, a global counter row, speculative provider tables, a separate requester budget for notices | Not in this task |

## Decisions taken within the delegated authority

The founder authorized reconciling the corrections directly unless they change scope, security architecture, infrastructure or cost. None does. These are the choices made, recorded so they can be challenged.

| Choice | Alternatives considered | Why |
|---|---|---|
| Recovery grant as a browser-bound cookie (8.14) | Reset the account failure counter only; mark the resetting network as known only | A counter reset is re-armed by about 20 more attacker failures. A network mark fails when a mobile network changes the address between the reset and the login (carrier NAT). A browser-bound one-use grant survives both |
| Two-window counting with conditional upserts (8.13) | Sliding logs; fixed windows with a 2x margin | Exact per key, two rows per key, no new infrastructure |
| Verification form with email and password (2.2) | Password only | Password managers fill login-shaped forms; a bare password field is often not filled |
| Reset requester cap 75 rather than an endpoint ceiling of 48 | Lower the endpoint | Keeps the founder's endpoint values; the email cap is a Task 3 provisional value |
| Expiry warning as VERIFICATION with a fresh link | ACCOUNT_NOTICE without a link | It is part of the verification purpose and gives the owner a working link and the "not me" action |
