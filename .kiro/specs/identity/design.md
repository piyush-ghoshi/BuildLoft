# Design Document

Feature: identity (Task 4). **Gate 2 draft, 2026-12-19, for founder review.** It implements [requirements.md](requirements.md) (Gate 1, revised) and the approved decisions D-01 to D-13 (DEC-024). It describes what will be built. **Nothing here is implemented: no code, no migration, no dependency has been added.** Numbers marked *provisional* are starting values to be replaced by measurements in the implementation task. Where a measurement does not exist yet, this document says so and does not invent one.

## Overview

Task 4 adds an `identity` module to the modular monolith. It uses Spring Security for the request pipeline, Spring Session JDBC for PostgreSQL sessions, Argon2id for passwords, and the Task 3 queue and email layer for every message. It adds one table family (account, token, policy record, event, throttle, known network) plus the Spring Session tables.

The design rests on six ideas.

1. **The session proves who, the database proves what.** A session holds only the account identifier, a credentials version and times. On every request the account row is read, and the account's state, email verification and authorities come from that row, so a disabled account, a password change or a reset takes effect on the next request without waiting for a session to be cleaned up.
2. **Secrets are derived, not stored.** A verification or reset token is a random identifier plus an HMAC computed with a server key. The database and the email queue hold only the identifier. A database copy, a dead job or a log therefore never contains a usable link.
3. **Verification needs the password, and the mailbox owner can say "not me".** This closes the pre-registration attack without removing login before verification (D-05, D-14).
4. **Hash first, then a short transaction.** Password hashing needs 19 MiB per run and a CPU-bound stretch whose length has not been measured yet (the Argon2 library is not in the project, and adding it is a Gate 3 step). It runs under a bounded permit pool, never while holding a database connection, and always before the transaction that writes the account and queues the email. That keeps `enqueue` transactions short, which DEC-023 requires.
5. **Throttle before expensive work, by refusing, never by waiting.** Counters live in PostgreSQL, are atomic per key, and have no global row.
6. **Do not build ahead.** No JWT, Redis, CAPTCHA, device fingerprint, remember-me, provider tables, roles or password-strength library.

### What the design changes in earlier assumptions

| Earlier assumption | Now | Why |
|---|---|---|
| Store only token hashes | Derived tokens (Requirement 9) | A hash cannot rebuild the link the queue needs to send |
| Replace the old token on every request | Up to 5 live tokens; retire others only after a queued message or a use | A throttled request must not destroy a good token, and email arrival order is not under our control |
| Verify when the link is opened | Verify only after a password and a button press | Scanners, bystanders and pre-registration |
| Task 3 requester caps 20 and 10 per hour | Raised by configuration (see Thresholds) | They would silently starve a classroom behind one address |
| Spring Security Argon2 defaults | Explicit parameters | The built-in default is 16 MiB, below the approved 19 MiB (checked in the Spring Security source) |
| Spring Session's own cleanup | Retention task through the Task 3 job maintenance | Bounded batches, one mechanism, same retention rules |

## Architecture

### Modules and packages (all under `app.buildloft.identity`)

| Package | Responsibility |
|---|---|
| `account` | Account entity access, state, credentials version, `CurrentAccount` |
| `signup`, `verification`, `login`, `reset`, `change` | One service per flow; controllers are thin |
| `password` | `PasswordPolicy` (length, normalization, blocklist), `PasswordHasher` (Argon2id, permits), blocklist resource |
| `token` | `TokenService` (issue, derive, check, use, retire), key set, token rows |
| `session` | Session repository wiring, `AccountSecurityContextRepository`, freshness check, absolute lifetime, logout operations, session retention task |
| `throttle` | `ThrottleService` (counters, known networks, protected mode), `NetworkKeyResolver` |
| `policy` | Versioned policy records and configuration |
| `event` | `SecurityEventRecorder` and retention |
| `mail` | Email templates (`identity.verify`, `identity.already-registered`, `identity.reset`, `identity.password-changed`) |
| `web` | Controllers, request and response DTOs, CSRF and header configuration, error mapping |
| `support` (test source) | `@WithAccount` style helper for later tasks |

Public APIs use DTOs. No entity leaves the module. The account identifier never appears in a URL or response.

### Request pipeline

```
Internet -> Caddy (one trusted hop) -> Spring Boot
   Tomcat RemoteIpValve (trusted proxy only)
   -> Spring Session filter (loads a session only if a cookie is presented; never creates one)
   -> CSRF filter (cookie token, header)
   -> AccountSecurityContextRepository (session attributes -> fresh account row -> Authentication)
   -> authorization rules (deny by default; per-endpoint access declarations)
   -> controller -> service (throttle -> cheap checks -> hash under permit -> short transaction)
```

Anonymous requests never create a session row: the request cache is disabled, anonymous authentication does not touch the session, and the CSRF token lives in a cookie.

### Flows

Each flow lists the order of work. "Counter" means an atomic upsert in its own autocommit statement. "Tx" means one short transaction. Hashing and the permit are never inside a Tx.

**Sign-up** `POST /api/v1/auth/signup`
1. CSRF, body size limit, shape validation, registration open, policy versions match configuration.
2. Challenge extension point (default: accept).
3. Counter: sign-up per network key; counter: sign-up per address hash. Over limit: 429.
4. Password policy (length, characters, blocklist, context candidates).
5. Hash the password under a permit (also for an address that already exists; the result is discarded in that case). No permit in time: 503.
6. Tx: lock-free insert of the account `ON CONFLICT (email_normalized) DO NOTHING`.
   - Inserted: policy records; token identifier generated; `enqueue` verification (params carry the identifier only, idempotency key `verify:<identifier>`, requester key = network key); if QUEUED, store the token row and retire tokens beyond the cap; event.
   - Conflict: `enqueue` "already registered" (no token); event.
7. Response: `202` with the same body in both cases, no session, no cookie other than CSRF.

**Verification** `POST /api/v1/auth/verify` `{token, password}`
1. CSRF; counter: verify per network key.
2. Parse the token and check its MAC (constant time) before touching the database or hashing. A malformed or forged token costs one HMAC and nothing else.
3. Read the token row and the account. If not live or not unverified: the generic failure.
4. Pair counter check (account, network). Then verify the password under a permit. Wrong password: failure counters, event, generic failure, token not consumed.
5. Tx: lock the account row; conditional `UPDATE auth_token SET used_at = now() WHERE id = ? AND used_at IS NULL AND retired_at IS NULL AND expires_at > now()`; if one row changed, set `email_verified_at` if null, retire other verification tokens, event. Zero rows: generic failure.

`POST /api/v1/auth/verify/not-me` `{token}`: steps 1 to 3, then Tx: lock the account row; delete the account only if it is still unverified (cascade removes tokens, policy records, known networks); delete its sessions; event. A mailbox owner's action, so it needs only the token.

`POST /api/v1/auth/verify/resend` `{email}`: counters (network, address hash); if an active unverified account exists, Tx: lock account, `enqueue`, store token if QUEUED. Same response either way.

**Login** `POST /api/v1/auth/login`
1. CSRF; network key; counter: login attempts per network key.
2. Pair check (account-key, network key) and protected-mode check (account-key over all networks, known networks exempt). Over limit: 429 with a retry-after value.
3. Read the account by address (autocommit, no transaction).
4. Verify the password under a permit; for an unknown address, a disabled account or a missing hash, verify against a fixed dummy hash so the work is the same. No permit in time: 503, not counted as a failure.
5. Failure: counters (pair, account, network failures), event, generic 401.
6. Success: rehash under a permit if the stored parameters are weaker than configured, then a short Tx: update the hash if needed, upsert the known network, event. The session is created with a new identifier (fixation protection) holding account identifier, credentials version, creation time, authentication time and method `password`. The session row is flushed immediately.

**Password reset request** `POST /api/v1/auth/password/forgot`: counters (network, address hash); if an active account exists, Tx: lock account, `enqueue` (type PASSWORD_RESET), store token if QUEUED. Same response, no matter what.

**Password reset completion** `POST /api/v1/auth/password/reset` `{token, newPassword}`
1. CSRF; counter; MAC check; token row live; new-password policy.
2. Hash the new password under a permit.
3. Tx: lock account row; conditional token use (also requires `credentials_version` equal to the one stored on the token); set hash, `credentials_version + 1`, `email_verified_at` if null; delete every session of the account; retire all other tokens of the account; delete known networks; event; then `enqueue` the "password changed" notice inside a nested savepoint so a failure cannot undo the change.

**Password change** `POST /api/v1/account/password` `{currentPassword, newPassword}` (needs a session; allowed for unverified accounts)
1. CSRF; counters (account and network); policy for the new password.
2. Verify the current password under a permit; hash the new one under a permit.
3. Tx: lock account row; check the credentials version still matches the session's; update hash and version; delete every other session; event; `enqueue` the notice in a nested savepoint.
4. The current session gets a new identifier and the new version, flushed immediately.

**Logout operations** `POST /api/v1/auth/logout` (this session), `/logout/others` (all but this), `/logout/everywhere` (all, including this). Each is one `DELETE` on the session tables, plus an event.

**Session state** `GET /api/v1/session`: returns `{authenticated, emailVerified}` and ensures the CSRF cookie exists. The only endpoint the SPA calls to learn who it is. Never cached.

## Decisions and alternatives

### Pre-registration protection (amendment A, OPEN D-14)

The attack: a person types someone else's address and a password they chose. If the mailbox owner later clicks the verification link, the account becomes email verified and the first person still knows its password.

| Option | How it works | Stops the attack? | Cost |
|---|---|---|---|
| **C (recommended): password at verification, "not me", unverified expiry** | Verifying needs the account password. The mailbox owner who did not register cannot do it. They can press "I did not create this account" (needs only the token) or reset the password (needs only the mailbox, and ends every session) | Yes. The owner can never verify the attacker's account by accident. They can destroy it or take it over safely | The legitimate registrant types the password again at verification, possibly on a phone. Sign-up still hashes. Three extra behaviors to build and test. Keeps D-05 as approved |
| A: passwordless sign-up | Sign-up collects only the email. The mailbox owner chooses the password on the verification page. No account exists before verification | Yes, by construction. There is nothing to pre-register | Simplest and least friction (the password is typed once, on the device that has the link). Removes hashing from sign-up and trivially equalizes sign-up timing. But there is no unverified account to log into, so D-05's login before verification would have no meaning |
| B: invalidate on verification | When the verification is not done from the registering browser, force a new password and revoke sessions | Yes | Needs a browser binding cookie, which an enumeration-safe sign-up must set for existing addresses too, plus a claim page. Most complexity, same result as A for the mailbox owner |
| D: do nothing | Verify on click | No. This is the documented pre-hijacking attack | None |

**Engineering judgment.** C satisfies every approved decision and removes the attack. A is better engineering if D-05 is not essential: less code, one fewer hash per sign-up, one fewer typing step. This design is written for C because D-05 was approved. The only parts that differ are the sign-up and verification flows and the account creation state; the rest is unchanged. Say which you prefer.

The scenario test of requirement 2.4 covers C. Under A it would become "no account exists before verification, so nothing can be taken over" plus a test that proves it.

### Token construction (amendment B)

The queue is persistent and asynchronous. A message can wait, retry or be redelivered for days (dead jobs are kept 30 days, finished messages 14). The link must be rebuilt at every attempt. Options:

| Option | Secret at rest while the message waits | Notes |
|---|---|---|
| Store the raw token in the email parameters | Yes, in `email_message.params` until the message finishes | Breaks the rule against plaintext secrets in persistent records. A database copy yields usable tokens for every pending message |
| Store the token encrypted in the parameters | Ciphertext only | Needs an encryption layer and a key anyway, plus key rotation for stored data, and it still stores the secret |
| **Derived token (chosen)** | Only a non-secret identifier | The link is computed when the message is rendered for sending. Nothing usable is stored |

**Construction.** `token = base64url(identifier[16 bytes] || mac[32 bytes])` with `mac = HMAC-SHA256(key[keyId], purpose || identifier || accountId)`. The identifier is 128 random bits from `SecureRandom`.

**Stored.** `auth_token(id = identifier, account_id, purpose, key_id, credentials_version, created_at, expires_at, used_at, retired_at)`. No token, no MAC.

**Check.** Parse; recompute the MAC with the row's key; constant-time compare; then the row state; then an atomic conditional `UPDATE ... SET used_at = now()` whose row count decides the winner. Every failure returns the same response.

**Template.** `identity.verify` and `identity.reset` receive `{tokenId}` and call `TokenService` to build the link at render time inside `SendEmailHandler`. The link is `<base>/verify#t=<token>` (fragment). `EmailLinks` gains one additive method that appends a fragment; its tests are extended. The message queue, job payloads, dead jobs, logs and `email_message.params` hold only `tokenId` (the idempotency key is `verify:<tokenId>`, no address).

**What an attacker gains** (requirement 9.3):

| Event | Gains |
|---|---|
| Database copy or backup only | No token. Identifiers without the key are useless. Pending messages show a recipient address, as they already do |
| Key only | Nothing without an identifier (they cannot guess a live 128-bit identifier) |
| Database copy and key | Can forge a valid token for any live identifier: verify or reset those accounts. This equals "database plus server secrets", which already means full compromise of authentication, but the key is not in the database and is rotated by key identifier |
| Log or dead-job record | Nothing: they hold only `tokenId` |
| The email itself | The link, as with any email-based flow. It is single use and expires |

**Key.** `buildloft.identity.token.keys.<id>` at least 32 bytes from the environment or a secret store, one current id. Rotation: add a new key, make it current, keep the old one until its tokens have expired (24 hours), then remove it. Tokens signed with a removed key fail the generic check.

**Lifecycle** (requirement 9.5):

```
issue:   Tx (account row locked)  -> enqueue QUEUED? -> insert auth_token(live), retire tokens beyond the cap
queue:   email_message(params: tokenId)  /  job payload: messageId
deliver: SendEmailHandler renders link from tokenId (same link on every retry or redelivery)
use:     MAC check -> row live? -> conditional UPDATE used_at (exactly one winner) -> effect, retire siblings
end:     used, retired or expired -> retention task deletes in batches (expired + 7 days kept for support, then removed)
```

**Throttled, blocked or failed enqueue** (amendment C): a token row is created only when `enqueue` returns QUEUED, inside the same transaction. THROTTLED, SUPPRESSED or DUPLICATE create none and retire none. A message that later fails or is blocked leaves its token live until expiry, and the user can ask again. Up to 5 live tokens per account and purpose coexist, and using any one retires the rest. Because the link depends only on the identifier, a redelivered email is identical to the first and reusing it fails.

**Lock order.** Every identity transaction that changes tokens takes the account row lock first, then `enqueue` takes its address and requester advisory locks (Task 3). All identity code follows that order, so the two lock families cannot form a cycle.

### Sessions (D-01, D-06, amendment E)

- **Library.** Spring Security plus Spring Session JDBC with the PostgreSQL tables created by an appended Flyway migration. Automatic schema initialization is off. (Spring Boot 4 starter coordinates are confirmed at Gate 3 against the Boot 4.2.1 dependency management; not added now.)
- **Content.** Plain attributes only: account identifier (as the principal name, indexed by Spring Session), credentials version, authentication time, authentication method. No serialized `SecurityContext`, so no Java deserialization and no stale authorities.
- **Freshness.** `AccountSecurityContextRepository` loads the attributes, reads the account row by primary key and builds the `Authentication`. Authorities are derived each request: `EMAIL_VERIFIED` only when `email_verified_at` is set; state DISABLED or a version mismatch ends the session and refuses the request.
- **Idle and absolute.** Idle: Spring Session's inactive interval (2 hours, sliding because the last-access time is written on requests). Absolute: the creation time plus 14 days, checked in the repository on every request; continued activity cannot extend it. Both configurable.
- **Fixation.** New identifier at login and at password change.
- **Logout variants.** Three distinct operations (4.5). A reset or password change deletes the other sessions in the same transaction as the password update.
- **Cookie.** Name `__Host-` prefixed in production (requires Secure, path `/`, no Domain), plain name in local development where there is no HTTPS. SameSite=Lax, HttpOnly.
- **Cleanup.** Spring's scheduled cleanup is turned off; a `RetentionTask` registered with the Task 3 maintenance deletes sessions past idle expiry or absolute lifetime in bounded batches. Reading already refuses expired sessions, so cleanup only reclaims storage.
- **Write overhead.** Spring Session updates the last-access time as requests commit. This is the cost of idle expiry. It is measured in the implementation report. If it matters, the update can be coarsened; this is not done up front.
- **Race (7.5).** A login that validated the password under version v and a reset that moves the account to v+1 can interleave. Whatever session the login creates carries v and is refused at its first request. A repeated concurrency test covers it.

### CSRF

Cookie-based token (`XSRF-TOKEN`, readable by JavaScript, `__Host-` prefixed in production) with the SPA sending it in a header. A cookie token is chosen over a session-stored token so sign-up and login need no session, which keeps anonymous requests from creating rows (7.2). SameSite=Lax on both cookies is the second layer. `GET /api/v1/session` makes sure the cookie exists. Spring Security's SPA request handler pattern is used (no custom crypto).

### Throttling (D-07, D-08)

**Storage.** `auth_throttle(scope, key, window_start, attempts)` with primary key (scope, key, window_start) and an atomic `INSERT ... ON CONFLICT DO UPDATE SET attempts = attempts + 1 RETURNING attempts`. Per key this is exact under concurrency (the row lock serializes only that key). There is no global row. Fixed windows: a burst at a window boundary can reach twice the limit; this is stated and accepted. Counters run in their own autocommit statements, never inside the business transaction, so a locked row is held for about a millisecond.

**Keys.** Network key: `HMAC(identity secret, trusted client address, IPv6 reduced to /64)`. Account key: `HMAC(identity secret, normalized address)`, computed for unknown addresses too.

**Layers.**

| Layer | Scope | Counted | Effect |
|---|---|---|---|
| Network ceiling | each endpoint class per network key | every request | 429 with a retry-after value |
| Network failures | login failures per network key | failures | 429 |
| Pair | (account key, network key) | failures | 429 for that pair |
| Protected mode | account key across all networks | failures | Attempts from networks that are **not** known networks of that account get 429; known networks continue under the pair limit. Decays with the window. No permanent lock |
| Global resource | hash permits and Task 3 email caps | in-process and per type | 503 retry-later; email THROTTLED |

**Known networks.** `known_network(account_id, network_key, last_success_at)`, at most 10 per account, kept 7 days (the same as the network key retention, D-11). A returning user after 8 days from the same place falls back to the pair limit, and to password reset by email if protected mode is active. This is the price of not keeping network data longer.

**Shared networks.** The ceilings are sized from the shared-network reference (100 users in 10 minutes). Network-level limits count every request, but the failure limits are what bite, so a classroom of honest users with a few typos stays well under them.

**Distributed attack on one account.** Protected mode bounds password verifications for one account to the threshold plus the known-network allowance. An attacker cannot make the real owner's usual network fail, and password reset by email always works (limited per address by the email layer).

**Trusted proxy (D-08).** `server.forward-headers-strategy=native` with Tomcat's remote IP valve restricted to the configured proxy address, one hop. The application reads the client address from the servlet request only. Production refuses to start without the proxy setting or with one that trusts everything. Tests run against a real embedded server so the Tomcat layer is exercised (MockMvc bypasses it): one run with the test client configured as the trusted proxy, one with it untrusted and sending a forged header.

**Not a global counter.** Global protection of the authentication endpoints is the hash permit pool plus the email caps. A shared counter row would be a new serialization point.

### Passwords (D-02, D-03, D-04)

- **Algorithm.** Spring Security's `Argon2PasswordEncoder` with explicit parameters (memory 19456 KiB, iterations 2, parallelism 1, 16-byte salt, 32-byte hash). It needs the Bouncy Castle provider; the Javadoc itself notes the current implementation does not use the parallelism and optimizations an attacker would, so the same parameters are a slightly weaker defense than a native build. That is accepted at this stage and recorded. Parameters are configuration; production refuses values below the minimum.
- **Rehash.** The library compares stored memory and iterations with the configured ones (`upgradeEncoding`); a login that finds weaker stored parameters rehashes after verifying, under a permit, outside a transaction.
- **Permits.** A fair semaphore of N permits and a short wait bound. N and the bound come from the benchmark (3.8). Rule of thumb for the benchmark: peak memory ≈ N × (19 MiB + overhead) must fit well inside the process budget (the baseline machine's working set is about 200 MiB idle), and N should not exceed the number of cores. Wait bound is a few seconds so a classroom burst queues instead of failing. These are not decided without numbers.
- **No connection held.** The account row is read before hashing (autocommit); the transaction opens after. A test samples the pool during hashing.
- **Unicode.** NFKC normalization, then code point count. The same Unicode rule runs in the browser (`String.prototype.normalize('NFKC')`, `Array.from(...).length`) and in Java (`Normalizer.normalize`, `codePointCount`). One shared JSON fixture of cases is read by both test suites. Control characters and invalid surrogates are rejected. No trimming.
- **Blocklist.** A resource file of entries of 15 or more code points. Candidate sources to evaluate at Gate 3, with their licences checked then: the NCSC top 100,000 list (published by the UK NCSC; licence not yet verified), the SecLists password collections (MIT licensed repository; individual files derive from public breaches and need a note). With a 15-character minimum almost all very common passwords are already too short, so the list's real value is the long ones (keyboard walks, repeated phrases, "iloveyou" doubled). Coverage limits, source, licence, retrieval date, count and the filtering rule are documented next to the file. Update before launch and then with each review.
- **Context candidates.** Exact match (normalized, case-folded) against the full address, its local part, its domain and the service names. No substring rule.
- **Weak patterns.** One character repeated, or a unit of up to four characters repeated across the whole password.

### Security notice (D-12)

`ACCOUNT_NOTICE` is a new `MessageType` (category SECURITY) so reset requests cannot use up its allowance. It needs additive Task 3 changes: the enum value, a throttle limits entry, and a **new migration** that replaces the message type check constraint. V2 stays untouched and its hash stays pinned. The notice is queued inside a savepoint so only its own queuing can fail, and it contains the event, the time and what to do. It contains no secret.

### Authorization primitives (D-05)

`CurrentAccount` (identifier, state, emailVerified) is built per request. Method security rules: authenticated endpoints require `EMAIL_VERIFIED` unless annotated `@AllowUnverified`. In Task 4 the unverified allow-list is exactly: read own state, resend verification, the three logouts, password change. A stand-in protected endpoint exists only in test code to exercise the rule. A startup test inspects every mapped endpoint and fails when one has no declared rule. A test helper creates unverified, verified and disabled accounts and signs in as them. No roles exist.

### Policy records (D-10)

`policy_record(account_id, kind, version, recorded_at)` with kinds TERMS_ACCEPTED, PRIVACY_NOTICE_ACKNOWLEDGED, AGE_ELIGIBILITY_CONFIRMED, and a place for later purpose-specific consent kinds. Versions and an `approved` flag come from configuration. Sign-up is refused while the flag is false in production. The interface shows draft wording as a draft. The 18+ rule is the configured minimum age, and the form asks for a statement only.

## Data Models

Proposed shape only. **No migration file exists yet.** The first appended migrations would be `V3` (identity tables, the `ACCOUNT_NOTICE` constraint change) and `V4` (Spring Session tables), with `PushedMigrationsTest` extended in the same change.

| Table | Columns (main) | Constraints and indexes | Retention |
|---|---|---|---|
| `account` | id bigserial, `email_normalized` text, `password_hash` text null, state (ACTIVE, DISABLED), `email_verified_at` null, `credentials_version` bigint default 1, created_at, updated_at | unique `email_normalized`; check lowercase and length 254; no role column | Unverified accounts deleted after 30 days (config, OPEN D-17) |
| `auth_token` | id uuid, account_id fk cascade, purpose (VERIFY_EMAIL, RESET_PASSWORD), key_id, `credentials_version`, created_at, expires_at, used_at null, retired_at null | partial index (account_id, purpose) for live tokens; index expires_at | Deleted 7 days after expiry, use or retirement |
| `policy_record` | id, account_id fk cascade, kind, version, recorded_at | unique (account_id, kind, version) | With the account |
| `security_event` | id, occurred_at, event_type, account_id null fk set null, `network_key` null | index occurred_at; partial index on network_key not null | Events 90 days; `network_key` cleared after 7 days |
| `auth_throttle` | scope, key bytea, window_start, attempts | primary key (scope, key, window_start); index window_start | Deleted after the window plus 1 hour |
| `known_network` | account_id fk cascade, network_key, last_success_at | primary key (account_id, network_key) | 7 days |
| Spring Session tables | as published by Spring Session for PostgreSQL | principal name index, expiry index | Our retention task, bounded batches |

No table stores a password, a token, an email address other than `account.email_normalized`, or a raw client address.

## Components and Interfaces

### Endpoints

| Method and path | Access | Class (throttle) |
|---|---|---|
| `GET /api/v1/session` | public | read |
| `GET /api/v1/policies` | public (current versions, draft flags) | read |
| `POST /api/v1/auth/signup` | public + CSRF | signup |
| `POST /api/v1/auth/verify`, `/verify/not-me`, `/verify/resend` | public + CSRF | verify |
| `POST /api/v1/auth/login` | public + CSRF | login |
| `POST /api/v1/auth/password/forgot`, `/password/reset` | public + CSRF | reset |
| `POST /api/v1/auth/logout`, `/logout/others`, `/logout/everywhere` | authenticated, allowed unverified | account |
| `POST /api/v1/account/password` | authenticated, allowed unverified | account |

All JSON. All errors use the standard `ApiError` envelope.

### Error codes

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Field problems, including password rules |
| 400 | `LINK_INVALID_OR_EXPIRED` | Any token failure: unknown, forged, used, retired, expired. One message, one timing |
| 401 | `AUTHENTICATION_FAILED` | Wrong password, unknown address, disabled account: identical |
| 401 | `SESSION_REQUIRED` | No valid session |
| 403 | `CSRF_INVALID` | Missing or wrong token |
| 403 | `EMAIL_NOT_VERIFIED` | Authenticated but unverified, on an endpoint that needs verification |
| 429 | `RATE_LIMITED` | With `Retry-After`. Same for existing and unknown accounts |
| 503 | `TEMPORARILY_BUSY` | No hash permit within the wait bound |
| 503 | `REGISTRATION_CLOSED` | Registration closed |

### Email templates

`identity.verify` (link in fragment), `identity.already-registered` (links to the login page and the reset page, no token), `identity.reset` (link in fragment), `identity.password-changed` (event and time, no link with authority). All escape every value through the Task 3 escaper and build links only through `EmailLinks`.

### SPA

Routes (each its own chunk): sign-up, login, check-email, verify, forgot, reset, account-security (change password and the three logouts). Session state through TanStack Query on `GET /api/v1/session`. A thin fetch wrapper adds the CSRF header. No password-strength library. The verification and reset pages: no third-party resources, no referrer, token read from the fragment then removed from the address bar, memory only, no request until the user acts. Form fields set `autocomplete="new-password"` or `"current-password"`, allow paste, show the code point count and passphrase guidance. The bundle impact is measured against the budgets (87.2 KiB entry, 90.9 of 115 total JS); it is not estimated here.

## Configuration

All under `buildloft.identity.*`, validated at startup.

| Property | Default | Notes |
|---|---|---|
| `registration.open` | false in production, true locally | Production also needs approved policy versions |
| `policies.{terms,privacy,age}.version` / `.approved` | placeholder / false | Drafts are labelled drafts |
| `minimum-age` | 18 | Provisional (D-10) |
| `password.min` / `.max` | 15 / 128 | |
| `hash.memory-kib` / `.iterations` / `.parallelism` | 19456 / 2 / 1 | Production refuses less |
| `hash.permits` / `.wait` | from benchmark | |
| `session.idle` / `.absolute` | 2h / 14d | |
| `token.verify-ttl` / `.reset-ttl` / `.max-live` | 24h / 30m / 5 | |
| `token.keys.*`, `token.current-key` | none | Required in production, 32 bytes or more |
| `network.hash-secret` | none | Required in production, 32 bytes or more |
| `network.trusted-proxies` | none | Required in production; never "all" |
| `events.retention` / `.network-key-retention` | 90d / 7d | D-11 |
| `unverified-expiry` | 30d | OPEN D-17 |
| `throttle.*` | see below | Provisional |

Production guard: refuse to start when the cookie is not Secure, CSRF is disabled, a secret is missing or short, trusted proxies are missing or open, hash parameters are below minimum, or registration is open with placeholder policies.

### Thresholds (provisional, to be confirmed by measurement)

Derived from the shared-network reference of 100 users in 10 minutes and from email caps. They are starting values, not claims.

| Control | Provisional value | Reasoning |
|---|---|---|
| Sign-up and resend per network key | 150 per hour | 100 sign-ups plus resends |
| Verify per network key | 300 per hour | 100 users, typos, retries |
| Login attempts per network key | 600 per 10 minutes | 100 users, a few attempts each |
| Login failures per network key | 100 per 10 minutes | Even if every user typos once |
| Login failures per (account, network) | 5 per 15 minutes | One person, a few honest typos |
| Protected mode: failures per account, all networks | 20 per hour | Far above honest use, far below guessing |
| Reset requests per network key | 60 per hour | |
| Email requester caps (Task 3 configuration) | VERIFICATION 200 per hour, PASSWORD_RESET 60, ACCOUNT_NOTICE 60 | Must exceed the endpoint ceilings so the visible 429 comes first, not a silent drop. The Task 3 defaults (20 and 10) would starve a classroom |
| Email global caps (Task 3) | unchanged for now | A burst from several colleges is a pilot-scale question for the pilot review (DEC-023) |

The 100-user reference and the 200 cap are what OPEN D-15 and D-16 ask you to confirm.

## Sensitive data handling

| Data | Where it lives | Never in |
|---|---|---|
| Password | Request memory while hashing; Argon2id hash in `account` | Logs, events, errors, cache, response, `email_message` |
| Token | Email to the mailbox; browser fragment and memory | Database, queue, dead jobs, logs, events, metrics, storage |
| Token identifier | `auth_token`, `email_message.params`, idempotency key | Not a secret |
| Network key | `security_event` (7 days), `auth_throttle`, `known_network` | Logs, responses |
| Email address | `account`, and the Task 3 pending message until it finishes | Logs, events, keys |
| Session identifier | Cookie and session table | Logs, events |

## Error Handling

- Failures of the same kind return identical responses, and the timing test sets a tolerance.
- The notification failing never undoes a password change (savepoint).
- A failed `enqueue` at sign-up fails the sign-up (the verification email is the point of it) and leaves nothing behind (single transaction).
- A failed `INSERT` of a token after QUEUED rolls the whole transaction back, including the queued message.
- Database unavailable: 500 with the standard envelope; no partial state because every flow's writes are in one transaction.
- Residual timing difference: new and existing addresses differ by a few database statements, against a hashing time that has not been measured yet but is expected to be much larger than a statement. The design equalizes statement counts where practical and measures the rest. If the measured difference exceeds the tolerance, the fallback is to move the account lookup and the email decision into a queued job so the request does constant work. That option is held back until a measurement justifies it.

## Testing Strategy

Real PostgreSQL (Testcontainers) for everything that matters, a real embedded server for the proxy and cookie behavior, the Mailpit path for the four email types, the process-kill pattern from Task 3 for one session-and-reset race.

| Area | Tests |
|---|---|
| Sign-up | Concurrent same address; existing vs new equality (status, body, timing); no session; policy records; closed registration; hashing outside any transaction (pool sampled); `enqueue` near the end |
| Verification | Pre-registration scenario (2.4) and the honest case; wrong password does not consume; double and concurrent use; "not me"; scanner replay; expired account removal |
| Tokens | Derivation and check; no secret in `email_message`, job payload, dead job, logs, events; five-token cap; throttled enqueue leaves tokens; duplicate delivery; key rotation; forged identifier |
| Passwords | Shared fixture for both languages; blocklist exact match; no substring rejection; context candidates; rehash on parameter change; permit limit under load; benchmark |
| Login and sessions | Fixation; cookie attributes; idle and absolute expiry; three logouts; disabled account; version mismatch; login and reset race; anonymous requests create no session rows |
| Throttling | Exactness under concurrency; shared-network reference including the email layer; distributed guessing against one account; known network exemption; counters have no global row; retry-after values |
| Network | Real client address; IPv4; IPv6 /64 grouping; spoofed header from an untrusted client; trusted proxy; misconfiguration refused at startup |
| Authorization | Deny by default (every endpoint has a rule); unverified allow-list exactly as listed; no roles or admin capability exist |
| Frontend | Component tests for each form state; shared password fixture; accessibility checks on the forms; bundle budgets |
| Operations | Production guard cases; log capture; Mailpit end to end for verify, already-registered, reset, password-changed |
| Performance | The measurements of requirement 14.1, cold and warm separate |

## Correctness Properties

### Property 1: No pre-registration takeover

A person who registered an address with a password cannot gain a verified account, or keep access, through the mailbox owner's actions: the owner cannot verify without that password, "not me" removes the account and its sessions, and a reset replaces the password and ends every session. **Validates: Requirements 2.2, 2.3, 2.4**

### Property 2: A token works exactly once

For any token, at most one use succeeds, however many concurrent or repeated submissions, and a redelivered email carries the same link and gains nothing. **Validates: Requirements 2.5, 9.4, 9.6, 9.9**

### Property 3: No usable secret at rest

No database row, queue payload, dead job, log line, event or metric contains a token or a password, and a database copy without the server key cannot produce a valid token. **Validates: Requirements 3.7, 9.1, 9.2, 9.3, 10.3**

### Property 4: Equal answers

For sign-up, login, reset request and resend, the status and body do not depend on whether the address has an account, and the time difference stays within the stated tolerance. **Validates: Requirements 1.3, 4.2, 5.1, 2.6**

### Property 5: Credential change ends access

After a password reset or change, no session created under the old credentials version can pass a request, including a session created concurrently. **Validates: Requirements 4.5, 5.4, 6.2, 7.4, 7.5**

### Property 6: Account state is read, not remembered

A disabled account, a missing account or a changed credentials version is refused on its next request, and email verification and authorities come from the account row. **Validates: Requirements 4.8, 7.4, 12.1**

### Property 7: Absolute lifetime

No session is accepted after its absolute lifetime, however active, and none after its idle timeout. **Validates: Requirements 4.4**

### Property 8: Bounded hashing without a connection

At most N password hashes run at once, the wait is bounded, and no database connection or transaction is held while hashing. **Validates: Requirements 3.5, 3.6, 6.3, 8.2**

### Property 9: Exact per-key throttling and no global row

Each counter increments atomically per key under concurrent requests, and no counter row is shared by all requests. **Validates: Requirements 8.1, 8.9**

### Property 10: No lock-out by an attacker

An attacker without a known network of an account cannot stop the owner from logging in from a known network or from resetting the password by email, and cannot make more password verifications than the stated bound. **Validates: Requirements 8.4, 8.5**

### Property 11: Unverified accounts are restricted by default

An authenticated endpoint without an explicit allowance refuses an unverified account with `EMAIL_NOT_VERIFIED`; the allow-list is exactly the five listed operations. **Validates: Requirements 2.8, 4.6, 12.2, 12.3**

### Property 12: Scanners change nothing

No `GET` and no page load changes an account, token or session. **Validates: Requirements 2.1, 2.9**

### Property 13: A throttled request destroys no token

A request whose email is throttled, suppressed or a duplicate leaves every existing live token unchanged and creates none. **Validates: Requirements 9.7, 9.8, 9.10**

### Property 14: Anonymous requests are free of state

An anonymous request, including a rejected one, creates no session row. **Validates: Requirements 7.1, 7.2**

### Property 15: Forwarded headers need a trusted proxy

A forged forwarded header from an untrusted source never changes the network key. **Validates: Requirements 8.7, 8.8**

## Security analysis

| Threat | Control | Residual risk |
|---|---|---|
| Pre-registration (pre-hijacking) | Property 1 | The registrant who reuses a weak password elsewhere is not helped; out of scope |
| Account enumeration | Property 4, no auto-login, identical errors | A small timing difference from a few extra database statements, to be measured against a stated tolerance and limited in how often it can be sampled by the throttles |
| Online guessing | 15-character minimum, blocklist, pair limit, protected mode, permits | Fixed-window boundary doubles a burst; passwords on the blocklist's blind spots |
| Distributed guessing | Protected mode | An attacker sharing a known network of the victim (same college) is limited by the pair limit only |
| Credential stuffing | Pair and network limits | Reused passwords from other breaches pass the blocklist; deferred breached-password check |
| Session theft | HttpOnly, Secure, `__Host-`, short idle, absolute lifetime, revocation | A stolen live cookie works until logout or reset; no device binding |
| Session fixation | New identifier at login and change | None known |
| CSRF | Cookie token plus header, SameSite=Lax | None known in same-origin deployment |
| XSS | CSP, no token or password in storage, React escaping | A script injection could act as the user during the session; CSP is the main control |
| Token theft from database or queue | Property 3 | Database and key together |
| Email flooding | Network and address limits, Task 3 caps | Soft global cap (DEC-023) |
| Link scanner consuming a token | Property 12 | None |
| Hash-based denial of service | Permits, throttles before hashing, forged tokens cost one HMAC | A distributed flood can fill the permit queue and cause 503s; it cannot exhaust memory |
| Lock-out as denial of service | No permanent lock, known networks | The owner on a new network during an attack must reset |
| Spoofed client address | Trusted proxy only, guarded startup | Misconfiguration after adding a CDN; mitigated by the review rule in 8.8 |
| Mass account creation for rating abuse | Throttles, email caps, unverified expiry | Not solved; handed to Task 14 |

## Challenges to approved decisions

Where evidence suggested a risk, I kept the decision and adjusted its implementation, except where noted.

| Decision | Finding | Outcome |
|---|---|---|
| D-05 login before verification | The pre-registration attack needs a mitigation, and the simplest mitigation (passwordless sign-up) removes what D-05 asks for | Kept, with C. D-14 asks you to confirm |
| D-02 Argon2id via Spring Security | Built-in default is 16 MiB (below your 19 MiB floor) and the Bouncy Castle implementation lacks optimizations an attacker has | Explicit 19456 KiB, accepted weakness recorded, benchmark before setting permits |
| D-03 and D-04 | A 15-character minimum makes a list of common short passwords nearly useless | List holds only long entries; coverage honestly stated |
| D-07 progressive protection | A per-account counter can be used to delay the owner | Known-network exemption; reset by email always works |
| D-12 notification | Reusing the reset message type lets reset spam starve the notice | New `ACCOUNT_NOTICE` type (OPEN D-16) |
| Task 3 caps | Requester caps of 20 and 10 per hour starve a classroom | Raised by configuration (OPEN D-15, D-16) |
| D-06 idle timeout | Spring Session slides the idle timeout with a write per request | Accepted for the pilot; measured |

I found no evidence that justifies reversing any approved decision.

## Dependencies and changes at Gate 3 (not installed, not created)

| Item | Why |
|---|---|
| `spring-boot-starter-security` | Request pipeline, CSRF, headers, password encoder abstraction |
| Spring Session JDBC (Boot 4 starter coordinates confirmed at Gate 3) | PostgreSQL sessions |
| `org.bouncycastle:bcprov-jdk18on` | Required by Spring Security's Argon2 implementation. A large jar (several MiB); the OSV scan covers it |
| `spring-security-test` (test scope) | Test support |
| Blocklist resource file | Data, not a dependency; licence checked first |
| Migrations V3, V4 | Tables above; `PushedMigrationsTest` extended |
| Task 3 additive changes | `ACCOUNT_NOTICE`, throttle entry, `EmailLinks` fragment method, configuration values |
| Frontend | No new dependency expected |

No new service, no Redis, no new container.

## Risks and open questions

| Item | Note |
|---|---|
| Hash timing and memory | Unknown until the benchmark. Permits and the wait bound are not fixed before it |
| Spring Boot 4 and Spring Security 7 details | The design relies on documented behavior; the first implementation step verifies `Argon2PasswordEncoder`, the SPA CSRF handler and the Boot 4 session starter against Boot 4.2.1 |
| Typing a long password again at verification | Friction on phones; the reason D-14 exists |
| Per-request account read | One more short query per request; measured |
| Classroom size | Provisional 100; D-15 |
| Legal review | The 18+ rule, wording, retention and consent records need your legal advice before real users (D-10, D-11) |
| Email provider | Real delivery is still deferred (RISK-028); verification email deliverability is unproven until then |

## What I need from you at this gate

1. Approve or change the requirements and this design.
2. Answer D-14 (recommended C, password at verification), D-15 (100 users per network), D-16 (new `ACCOUNT_NOTICE` type and raised requester caps) and D-17 (30-day unverified expiry).
3. Gate 3, the implementation task breakdown, starts only after that. No code, migration or dependency is added before it is approved.
