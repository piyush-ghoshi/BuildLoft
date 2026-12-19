# Design Document

Feature: identity (Task 4). **Gate 2, conditionally approved 2026-12-19 (DEC-025) and reconciled with corrections A to F and decisions D-14 to D-17.** It implements [requirements.md](requirements.md). The implementation plan is [tasks.md](tasks.md) (Gate 3, presented for approval). **Nothing here is implemented: no code, no migration, no dependency has been added.** Numbers marked *provisional* are starting values to be replaced by measurements. Where a measurement does not exist yet, this document says so and does not invent one.

## Overview

Task 4 adds an `identity` module to the modular monolith. It uses Spring Security for the request pipeline, Spring Session JDBC for PostgreSQL sessions, Argon2id for passwords, and the Task 3 queue and email layer for every message.

The design rests on seven ideas.

1. **The session proves who, the database proves what.** A session holds only the account identifier, a credentials version and times. On every request the account row is read; state, email verification, policy state and authorities come from that row.
2. **Secrets are derived, not stored.** A verification or reset token is a random identifier plus an HMAC computed with a server key. The database and the email queue hold only the identifier, and the link is rebuilt, after a validity check, when the email is rendered.
3. **Verification needs the password, the mailbox owner can say "not me", and a mailbox is not a person.** Pre-registration cannot be turned into access, and an attacker's policy acceptance never carries over to the mailbox owner.
4. **Hash first, then a short transaction.** Hashing runs under a bounded permit pool with a bounded waiting queue, never while holding a database connection, and always before the transaction that writes and queues email (DEC-023).
5. **Throttle before expensive work, by refusing, never by waiting,** with counters that bound every sliding interval and email-class ceilings that sit below the email caps.
6. **Recovery is designed and tested, not assumed.** A reset gives the resetting browser a one-use recovery grant that works through protected mode.
7. **Do not build ahead.** No JWT, Redis, CAPTCHA, device fingerprint, remember-me, provider tables, roles or password-strength library.

### Changes from the first Gate 2 draft

| Topic | Before | Now | Correction |
|---|---|---|---|
| Recovery after reset | Known networks deleted; nothing replaced them | Recovery grant cookie; tested recovery sequence | A |
| Token rules | "Reset retires every other token" next to "reset and verification do not affect each other" | Issuance never touches the other purpose; use or credential change retires by version; both concurrent orders specified | B |
| Policy records after recovery | Kept | Voided and re-accepted when an unverified account is recovered by reset | C |
| Hash permits | Permits and a wait | Permits, a bounded waiting queue and a wait; benchmark at 1, 2, 4, 8 | D |
| Blocklist | Candidate sources named | Licence and availability verified before bundling; stop and ask if none passes | E |
| Tokens and delayed email | MAC check at use | Plus render-time suppression, key revocation, unknown-key handling, delayed-delivery tests | F |
| Throttle windows | Fixed windows, "burst at boundary accepted" | Two-window rule bounds every sliding interval | D-16 |
| Email allowances | Reset endpoint and requester cap both 60 | Endpoint ceilings at most 80 % of the requester cap; per-address sums below per-recipient caps; ACCOUNT_NOTICE without requester key; checked at startup | D-16 |
| Verification form | Password only | Email and password, login-shaped, show-password control | D-14 |
| Unverified accounts | 30-day deletion | Fixed deletion time at creation, one warning, transactional deletion, inline deletion on re-registration | D-17 |

## Architecture

### Packages (all under `app.buildloft.identity`)

| Package | Responsibility |
|---|---|
| `account` | Account access, state, credentials version, `CurrentAccount`, unverified expiry and warning tasks |
| `signup`, `verification`, `login`, `reset`, `change`, `policy` | One service per flow; thin controllers |
| `password` | `PasswordPolicy`, `PasswordHasher` (Argon2id, permit pool), blocklist resource and its record |
| `token` | `TokenService`, `TokenKeys` (rotation, revocation), token rows, render-time link building |
| `session` | `AccountSecurityContextRepository`, absolute lifetime, logout operations, session retention |
| `throttle` | `ThrottleService` (two-window counters, protected mode, known networks), `RecoveryGrants`, `NetworkKeyResolver` |
| `event` | `SecurityEventRecorder` and retention |
| `mail` | Templates `identity.verify`, `identity.already-registered`, `identity.expiry-warning`, `identity.reset`, `identity.password-changed` |
| `web` | Controllers, DTOs, security configuration, error mapping |
| `support` (test source) | Helper to create and sign in as unverified, verified, policy-pending or disabled accounts |

Module rule: `identity` depends on `email` and `jobs`; neither depends on `identity`. No entity leaves the module. The account identifier never appears in a URL or a response.

### Request pipeline

```
Internet -> Caddy (one trusted hop) -> Spring Boot
   Tomcat remote IP valve (configured proxy only)
   -> Spring Session filter (loads a session only when a cookie is presented; never creates one)
   -> CSRF filter (cookie token, header)
   -> AccountSecurityContextRepository (session attributes -> account row -> Authentication)
   -> authorization (deny by default; per-endpoint declarations; RESTRICTED or UNRESTRICTED)
   -> controller -> service: throttle -> cheap checks -> hash under permit -> short transaction -> enqueue last
```

Anonymous requests never create a session row: the request cache is disabled, anonymous authentication does not touch the session, and the CSRF token lives in a cookie.

### Flows

"Counter" is an autocommit conditional upsert (Throttling). "Tx" is one short transaction. Hashing and permit waits are never inside a Tx, and no connection is held during them. Every Tx that changes tokens takes the account row lock first; `enqueue` then takes its own advisory locks (Task 3). All identity code follows this order, so the two lock families cannot form a cycle.

**Sign-up** `POST /api/v1/auth/signup`
1. CSRF, body size, shape validation, registration open, submitted policy versions equal the configured ones.
2. Challenge extension point (default accept).
3. Counters: VERIFICATION class per network key; sign-up per address key. Over a limit: 429.
4. Password policy.
5. Hash under a permit (also for an existing address; the result is then discarded). No permit: 503.
6. Tx: insert the account `ON CONFLICT (email_normalized) DO NOTHING` with `unverified_delete_at = now() + expiry`.
   - Inserted: policy records; new token identifier; `enqueue` VERIFICATION (params: tokenId and deletion date; key `verify:<tokenId>`; requester key: network key); if QUEUED insert the token row; event.
   - Conflict with an unverified account past its deletion time: lock it, recheck, delete under the deletion rules, insert the new account (1.8).
   - Other conflict: `enqueue` VERIFICATION with template `identity.already-registered` (no token; key `already:<random>`); event.
7. `202`, same body in every case, no session.

**Verification** `POST /api/v1/auth/verify` `{token, email, password}`
1. CSRF; counter per network key (verify class).
2. Parse the token and check its MAC (constant time) before any database read or hash. A forged token costs one HMAC.
3. Read the token row and the account (autocommit). Not live, account not unverified, past deletion time, or the email does not match the account: generic failure.
4. Pair failure limit; verify the password under a permit; remember the credentials version read in step 3. Wrong password: failure counters, event, generic failure, token not consumed.
5. Tx: lock the account row; recheck unverified, not past deletion time, credentials version unchanged; conditional use (`UPDATE auth_token SET used_at = now() WHERE id = ? AND used_at IS NULL AND retired_at IS NULL AND expires_at > now()` and key not revoked); one row changed: set `email_verified_at`, clear `unverified_delete_at`, retire the other verification tokens, event. Otherwise generic failure.

**Not me** `POST /api/v1/auth/verify/not-me` `{token}`: steps 1 to 3 without email and password, then Tx: lock the account, recheck unverified, delete under the deletion rules, event.

**Resend** `POST /api/v1/auth/verify/resend` `{email}`: counters (VERIFICATION class per network key, resend per address key); if an active unverified account exists and is not past deletion, Tx: lock account, `enqueue`, insert token if QUEUED, retire the oldest beyond 5. Same response either way. The deletion time is not changed.

**Login** `POST /api/v1/auth/login` `{email, password}`
1. CSRF; network key; counter: login attempts per network key; network failure limit.
2. Account key; pair failure limit; protected mode: if active and the network is not known for the account, accept the attempt only with a valid recovery grant cookie for this account key. Else 429 with retry-after.
3. Read the account (autocommit).
4. Verify under a permit, with a dummy hash for an unknown address, a disabled account, an unverified account past deletion or a missing hash. No permit: 503, not counted as a failure.
5. Failure: counters (pair, account, network), grant failure count, event, generic 401.
6. Success: rehash under a permit if the stored parameters are weaker; Tx: update the hash if needed, upsert the known network, mark a presented grant used, event. Create the session with a new identifier holding account identifier, credentials version, creation time, authentication time and method `password` (or `password+recovery`). Flush at once.

**Reset request** `POST /api/v1/auth/password/forgot` `{email}`: counters (PASSWORD_RESET class per network key, reset per address key); no protected-mode check; if an active account not past deletion exists, Tx: lock account, `enqueue` PASSWORD_RESET (key `reset:<tokenId>`), insert token if QUEUED, retire the oldest beyond 5. Same response either way.

**Reset completion** `POST /api/v1/auth/password/reset` `{token, newPassword}`
1. CSRF; counter; MAC check; token row live; new-password policy.
2. Hash the new password under a permit.
3. Tx: lock the account; conditional token use requiring the token's credentials version to equal the account's; set the hash; `credentials_version + 1`; delete every session; retire every outstanding token of both purposes; delete known networks; if `email_verified_at` was null: set it, clear the deletion time, delete policy records and set `policy_acceptance_pending`; create a recovery grant (store the hash, return the value); event; savepoint, `enqueue` ACCOUNT_NOTICE, release or roll back to the savepoint.
4. Response sets the recovery cookie and tells the SPA to show the login page. No session.

**Password change** `POST /api/v1/account/password` `{currentPassword, newPassword}` (restricted allowed)
1. CSRF; counters (account and network); new-password policy.
2. Verify the current password under a permit, noting the credentials version from the session; hash the new one under a permit.
3. Tx: lock the account; version unchanged; update hash and version; delete every other session; retire every outstanding token; invalidate recovery grants; event; savepoint for the notice.
4. Rotate the current session identifier and write the new version. Flush.

**Policy acceptance** `POST /api/v1/account/policies` `{termsVersion, privacyVersion, ageEligible}` (restricted allowed): versions must equal the configured current ones; Tx: insert the three records, clear `policy_acceptance_pending`, event.

**Logout** `POST /api/v1/auth/logout`, `/logout/others`, `/logout/everywhere`: one `DELETE` on the session tables each, plus an event.

**Session state** `GET /api/v1/session`: `{authenticated, emailVerified, policyAcceptanceRequired, unverifiedDeletionDate}`; ensures the CSRF cookie; never cached.

### Background work (Task 3 maintenance thread, bounded batches)

| Task | Selection | Work per account, in its own short Tx |
|---|---|---|
| Expiry warning | unverified, `expiry_warned_at` null, `unverified_delete_at - warning <= now()`, `FOR UPDATE SKIP LOCKED`, limit batch | recheck; `enqueue` VERIFICATION `identity.expiry-warning` (no requester key, key `expiry-warning:<accountId>`); insert token if QUEUED; set `expiry_warned_at` whatever the outcome; event |
| Unverified deletion | unverified, `unverified_delete_at <= now()`, `FOR UPDATE SKIP LOCKED`, limit batch | recheck; delete sessions by principal; delete the account (cascade); events lose the account link |
| Session cleanup | idle or absolute expiry passed | delete in batches |
| Token cleanup | used, retired or expired more than 7 days ago | delete in batches |
| Throttle, grant, known-network and event retention | per Configuration | delete in batches; clear event network keys after 7 days |

## Decisions and alternatives

### Pre-registration protection (D-14, option C, approved)

Verification requires the token, the email address and the account password, and a button press. The mailbox owner who did not register cannot verify. They can delete the account with "I did not create this account", or reset the password. A reset of a previously unverified account makes it email verified, ends every session including the attacker's, retires the attacker-era tokens, voids the policy records and makes the account restricted until the owner accepts the policies and makes the eligibility statement. Unverified accounts are deleted 30 days after creation.

### Recovery after reset (correction A)

**The problem, confirmed.** The first draft deleted known networks at reset (sensible: an attacker who once logged in from a network should not keep an exemption) while protected mode refuses unknown networks. During an attack the owner completes a reset and then cannot log in from anywhere, because no network is known any more. The draft's claim that "reset by email always works" was true for the reset and false for the login after it.

**Options.**

| Option | Effect | Weakness |
|---|---|---|
| Reset the account failure counter | Protected mode ends | The attacker re-arms it with about 20 failures, within seconds |
| Mark the resetting network as known | Login from the same network works | On mobile networks the public IPv4 address can change between two requests (carrier NAT); the owner may reset on a phone and log in on a laptop |
| **Recovery grant (chosen)** | The browser that completed the reset can log in once, from any network, within 15 minutes, through protected mode | Only that browser. A second device on an unknown network waits for protected mode to end or does its own reset |

**Grant.** On reset success the server creates 32 random bytes, stores their SHA-256 with the account, the new credentials version, an expiry and counters, and sets `__Host-recovery` (production; plain name locally): HttpOnly, Secure, SameSite=Strict, path `/`, 15 minutes. The login checks the hash, the account key, the credentials version, the expiry and that it is unused. A grant bypasses protected mode only; the network ceilings and the pair failure limit still apply, and three failures burn it. A later reset or a password change invalidates it. After the recovery login the network becomes known, so later logins from it pass protected mode normally.

**What the owner gets, exactly as tested (8.15):** login from the resetting browser within 15 minutes from any network; login afterwards from that network; login from other known networks under the pair limit. Not guaranteed while an attack continues: login from a new device on an unknown network (it needs its own reset or the end of the failure window, one hour provisionally).

### Token construction, lifecycle and rotation (correction B, F)

**Construction.** `token = base64url(identifier[16] || mac[32])`, `mac = HMAC-SHA256(key[keyId], purpose || 0x00 || identifier || accountId)` through `javax.crypto.Mac`; comparison through `MessageDigest.isEqual`. Identifiers from `SecureRandom`. No custom primitive.

**Stored.** `auth_token(id, account_id, purpose, key_id, credentials_version, created_at, expires_at, used_at, retired_at)`. No token, no MAC.

**Rules.**

| Event | Verification tokens | Reset tokens | Grant |
|---|---|---|---|
| Verification email queued | new one; oldest retired if more than 5 live | unchanged | unchanged |
| Reset email queued | unchanged | new one; oldest retired if more than 5 live | unchanged |
| Request THROTTLED, SUPPRESSED, DUPLICATE | unchanged, none created | unchanged, none created | unchanged |
| Message later FAILED, BLOCKED or never delivered | stays live until expiry | stays live until expiry | unchanged |
| Verification succeeds | all others retired | unchanged | unchanged |
| Reset succeeds | all retired | all retired | new grant |
| Password change | all retired | all retired | all invalidated |
| Account deleted | gone (cascade) | gone | gone |

**Concurrent verification and reset** (both lock the account row first):

| Order | Result |
|---|---|
| Verification commits first | Account email verified; sign-up policy records kept; reset then succeeds (its token's version is unchanged), version +1, remaining tokens retired, policy records kept because the account was already verified |
| Reset commits first | Version +1, all tokens retired, account email verified, policy records voided (it was unverified); verification then fails generically: its token is retired, and its password check was made against the previous version |

A password checked before the lock is confirmed inside the transaction by an unchanged credentials version. Tests force both orders with latches, as `EmailIdempotencyConflictTest` does in Task 3. Two concurrent uses of one token and two concurrent resets are covered too.

**Render-time check.** The identity templates build the link through `TokenService.linkFor(tokenId)`, which requires: token live, key present and not revoked, account present and active, not past deletion, credentials version equal. Otherwise it signals that the message is obsolete and the send handler finishes it SUPPRESSED without calling the provider. This is an additive Task 3 change (a new exception type the handler recognizes, one new test, existing tests unchanged).

**Delayed delivery.** Expiry is fixed at issue. A message delivered late carries a link that is checked against the row at use, and was already checked at render. A deleted account's pending message is suppressed at render, and its token row no longer exists at use.

**Keys.**

| Case | Behavior |
|---|---|
| Normal | `keys.<id>` values (32 bytes or more), `current-key` signs, all listed keys verify |
| Rotation | Add a new key, make it current; keep the old one at least the longest token lifetime (24 hours) and then remove it |
| Pending email, retry, duplicate delivery | Render with the key id on the row; every delivery of one message has the same link |
| Expired token | Fails at use, suppressed at render, whatever the key |
| Compromised key | List its id in `revoked-keys` and make another key current: every token it signed fails at use, pending messages using it are suppressed at render; affected users request again. Remove the key later. The operator procedure is in the identity guide |
| Removed key with live rows | Fails generically; suppressed at render |
| Missing or invalid configuration | Production refuses to start (missing current key, short key, current key not in the set, malformed id); locally a random key is created with a warning |

**What an attacker gains:** database copy alone, nothing usable; key alone, nothing without a live identifier; both, the ability to forge tokens for live identifiers (equal to a compromise of database and server secrets; revoke the key); a log or dead job, nothing; the email, the link (single use, short-lived).

**Lifecycle.**

```
issue:   Tx (account locked) -> enqueue -> QUEUED? insert token row, retire oldest beyond 5 : nothing
queue:   email_message params {tokenId, deletionDate}; job payload {messageId}
render:  linkFor(tokenId): live? key ok? account ok? version ok? -> link in fragment : SUPPRESSED
deliver: once or several times, same link
use:     MAC (constant time) -> row live -> conditional UPDATE used_at (one winner) -> effect -> retire per the table
end:     used, retired or expired -> deleted 7 days later in batches
```

### Policy acceptance after recovery (correction C)

Policy records belong to the person who knew the password when they were made. A reset of an unverified account means the person now holding the password may not be the registrant, so the records are deleted, an event is recorded, and `policy_acceptance_pending` is set. While pending, only the restricted allow-list is reachable; the SPA shows the policy screen after login. Mailbox control is not evidence of age or acceptance. Verification with the password keeps the records (same password holder). A reset of an already verified account keeps them.

### Sessions (D-01, D-06, correction E)

- Spring Security with Spring Session JDBC on PostgreSQL; tables from an appended migration; automatic schema initialization off.
- Plain attributes only (account identifier as principal name, credentials version, authentication time and method); no serialized security context.
- Per request, `AccountSecurityContextRepository` reads the account by primary key and builds the authorities: `RESTRICTED` always, `UNRESTRICTED` only when email verified and no policy acceptance pending. Disabled, missing, unverified past deletion, or a version mismatch ends the session and refuses the request.
- Idle 2 hours (Spring Session's inactive interval, sliding), absolute 14 days (creation time checked per request; activity cannot extend it).
- New identifier at login and at password change; flush at once.
- Cookie: `__Host-` prefixed in production, HttpOnly, Secure, SameSite=Lax, path `/`, no Domain.
- Spring's scheduled cleanup off; our retention task deletes in batches.
- The last-access write per request is the cost of a sliding idle timeout; it is measured, and coarsened only if the measurement shows a need.
- Login and reset race: whatever session the login creates carries the old version and is refused at its first request.

### CSRF

Cookie token (`XSRF-TOKEN`, `__Host-` prefixed in production) returned in a header, using Spring Security's documented single-page application support. A cookie token keeps sign-up and login sessionless. SameSite on every cookie is the second layer.

### Throttling (D-07, D-08, D-16)

**Counting.** `auth_throttle(scope, key, window_start, count)`. A ceiling of L per window w is checked as: read the previous window's count p; then `INSERT ... ON CONFLICT DO UPDATE SET count = count + 1 WHERE auth_throttle.count + :p < :L RETURNING count`; no row returned means refused. Admitted requests in any interval of length w are then at most L (the interval spans at most two windows, and every admission saw their sum below L). Email-class ceilings count admitted requests only, so a refused flood does not extend its own penalty. Failure limits count failures with a plain increment. Each statement is autocommit and locks one row for about a millisecond. No row is shared by all requests.

**Keys.** Network key: HMAC of the trusted client address (IPv6 /64). Account key: HMAC of the normalized address, counted the same way for unknown addresses.

**Layers.**

| Layer | Scope | Counts | Effect |
|---|---|---|---|
| Email-class ceiling | per network key, per class, summed over every producer endpoint | admitted | 429 |
| Per-address ceiling | per address key, per producer endpoint | admitted | 429 |
| Login attempts | per network key | attempts | 429 |
| Network failures | per network key | login failures | 429 |
| Pair | account key and network key | failures | 429 for that pair |
| Protected mode | account key over all networks | failures | unknown networks refused unless they present a recovery grant |
| Global resource | hash permits; Task 3 global caps | in process; per class | 503; THROTTLED |

**Known networks.** At most 10 per account, kept 7 days (as the network key retention), deleted at reset and password change.

**Trusted proxy.** Tomcat's remote IP valve trusts only the configured proxy address and one hop; the application reads the client address from the request only. Production refuses to start without the setting or with one that trusts everything. Tests run on a real embedded server, because MockMvc bypasses Tomcat.

### Email allowances (D-16)

| Class | Producers | Endpoint ceiling per network key (provisional) | Email requester cap | Per-address endpoint ceilings | Email per-recipient cap |
|---|---|---|---|---|---|
| VERIFICATION | sign-up (new and existing), resend, expiry warning (system, no requester) | 160 per hour, shared by sign-up and resend | 200 (approved) | sign-up 2, resend 2 per hour | 5 (one left for the warning) |
| PASSWORD_RESET | reset request | 60 per hour (approved) | 75 (raised from 60) | 4 per hour | 5 |
| ACCOUNT_NOTICE | reset completed, password changed | not applicable: no requester key | not applied | credential changes 4 per hour per account | 5 |

**Why equal limits were not enough.** With fixed hourly windows an endpoint ceiling of 60 can admit 120 in one sliding hour, while the email cap counts a sliding hour, so the email layer would silently drop up to half of a burst after the endpoint had accepted it. The two-window rule makes the endpoint bound hold for every sliding hour, so equality would now hold in arithmetic; the 80 % rule adds margin for requests that reach the email layer milliseconds later than the endpoint check, for clock reads by two components, and for later configuration drift. The application checks rules (a) and (b) of 8.16 at startup.

**Global caps** stay as in Task 3 (VERIFICATION 500, PASSWORD_RESET 300 per hour) and ACCOUNT_NOTICE 200 provisionally; several colleges at once is a pilot-review question (DEC-023). The soft-cap bound of DEC-023 assumes short enqueue transactions; every flow above keeps hashing outside and `enqueue` last.

### Passwords (D-02, D-03, D-04, corrections D and E)

- Spring Security `Argon2PasswordEncoder` with explicit parameters: memory 19456 KiB, 2 iterations, parallelism 1, salt 16 bytes, hash 32 bytes (the library's own default is 16 MiB, below the approved floor). Requires Bouncy Castle. The library notes its implementation lacks optimizations an attacker can use; recorded as an accepted asymmetry.
- Rehash on login through the library's `upgradeEncoding`, under a permit, outside the transaction.
- **Permit pool.** A fair semaphore of N running hashes, a waiting count limited to M, a maximum wait W. A request that finds M waiters is refused at once; one that waits longer than W is refused; both with 503 and retry-after. Waiting holds a request thread but no connection. M bounds the threads a burst can occupy, which protects unrelated requests (the default Tomcat pool is 200 threads). Virtual threads are not enabled; they are a measured option if the benchmark shows thread exhaustion.
- **Benchmark (before N, M, W are fixed).** 1, 2, 4 and 8 concurrent hashes, cold and warm, on the baseline machine with the CPU clock recorded (RISK-016): CPU use, heap and process memory, memory per extra concurrent hash, hash and endpoint latency percentiles, connections in use, latency of `/api/v1/features` during the burst, behavior at the limit. Selection rule: the largest N whose p95 stays acceptable and whose memory fits inside the process budget with margin, never above the core count; M about 2N; W a few seconds. The chosen values and their evidence are recorded. Hash parameters are never lowered.
- **Unicode.** NFKC, then code point count, in Java (`Normalizer`, `codePointCount`) and the browser (`normalize('NFKC')`, `Array.from(...).length`), checked by one shared JSON fixture. Control characters and invalid surrogates rejected. No trimming.
- **Blocklist.** Before bundling, a selection record verifies source, licence and maintained availability, and documents coverage, entry count, filter, retrieval date, update policy, measured memory and limitations. Candidates to evaluate: the UK NCSC top 100,000 list; the Have I Been Pwned Pwned Passwords data; the SecLists password collections (MIT-licensed repository, breach-derived content). None is verified yet. The bundled set contains entries of 15 to 128 code points after normalization, held in a hash set (memory measured; expected well under 1 MiB, not yet measured). If no licence permits bundling, the implementation stops and asks the founder. Generated candidates (keyboard rows, digit and letter runs, repeated units, context words) are computed, not stored.
- **Context candidates.** Exact match only: full address, local part, domain, service names.

### Security notice (D-12)

ACCOUNT_NOTICE (category SECURITY) with its own counters and no requester key. Queued inside a savepoint of the credential-change transaction: if queuing throws, the savepoint is rolled back, an event and a warning are recorded, and the password change commits. A THROTTLED outcome is not a failure.

### Authorization primitives (D-05)

`CurrentAccount` (identifier, state, emailVerified, policyAcceptancePending, deletionTime) per request. Authenticated endpoints require `UNRESTRICTED` unless annotated `@AllowRestricted`; the Task 4 allow-list is exactly: own state, resend, accept policies, three logouts, change password. Errors `EMAIL_NOT_VERIFIED` and `POLICY_ACCEPTANCE_REQUIRED`. A startup test fails when an endpoint has no declared rule. A stand-in protected endpoint exists only in test code. No roles.

### Policy records (D-10)

`policy_record(account_id, kind, version, recorded_at)`; kinds TERMS_ACCEPTED, PRIVACY_NOTICE_ACKNOWLEDGED, AGE_ELIGIBILITY_CONFIRMED, and room for a purpose-specific consent kind. Versions and an `approved` flag are configuration. Production refuses open registration with unapproved versions. Draft wording is labelled as draft.

## Data Models

Proposed shape only. **No migration exists.** Each migration is created and pushed by the task that first uses it (tasks.md), with the next free version number and `PushedMigrationsTest` extended in the same change.

| Table | Main columns | Constraints and indexes | Retention |
|---|---|---|---|
| `account` | id bigserial, `email_normalized`, `email_delivery` (V4, DEC-027: the accepted local-part casing with the domain lowercased; every account message goes here, never to the address typed in a later request), `password_hash` null, state, `email_verified_at` null, `unverified_delete_at` null, `expiry_warned_at` null, `policy_acceptance_pending` bool, `credentials_version` bigint, created_at, updated_at | unique `email_normalized`; check: `lower(email_delivery) = email_normalized`, ASCII, at most 254; check: verified accounts have no deletion time; partial indexes on `unverified_delete_at` for the two maintenance tasks; no role column | Unverified: deleted at `unverified_delete_at` |
| `policy_record` | account_id fk cascade, kind, version, recorded_at | unique (account_id, kind, version) | With the account; voided per 10.7 |
| `security_event` | id, occurred_at, event_type, account_id fk set null, network_key null | index occurred_at; partial index network_key not null | 90 days; network key cleared after 7 |
| `auth_throttle` | scope, key bytea, window_start, count | primary key (scope, key, window_start); index window_start | Window plus one window |
| `known_network` | account_id fk cascade, network_key, last_success_at | primary key (account_id, network_key) | 7 days; cleared at reset and change |
| `recovery_grant` | grant_hash bytea primary key, account_id fk cascade, credentials_version, expires_at, used_at, failures | index expires_at | 1 day after expiry |
| `auth_token` | id uuid, account_id fk cascade, purpose, key_id, credentials_version, created_at, expires_at, used_at, retired_at | partial index (account_id, purpose) for live tokens; index expires_at | 7 days after expiry, use or retirement |
| Spring Session tables | as published by Spring Session for PostgreSQL | principal name and expiry indexes | Our retention task |
| `email_message` (Task 3) | new migration replaces the message-type check to add ACCOUNT_NOTICE | V2 unchanged and pinned | Task 3 rules |

No table stores a password, a token, a recovery-grant value, a raw client address, or an email address other than `account.email_normalized`, `account.email_delivery` and the Task 3 pending message.

## Components and Interfaces

### Endpoints

| Method and path | Access | Throttle class |
|---|---|---|
| `GET /api/v1/session` | public | read |
| `GET /api/v1/policies` | public (current versions, draft flags) | read |
| `POST /api/v1/auth/signup` | public + CSRF | VERIFICATION class, sign-up per address |
| `POST /api/v1/auth/verify`, `/verify/not-me` | public + CSRF | verify per network; pair |
| `POST /api/v1/auth/verify/resend` | public + CSRF | VERIFICATION class, resend per address |
| `POST /api/v1/auth/login` | public + CSRF | login layers |
| `POST /api/v1/auth/password/forgot` | public + CSRF | PASSWORD_RESET class, per address |
| `POST /api/v1/auth/password/reset` | public + CSRF | reset completion per network |
| `POST /api/v1/auth/logout`, `/logout/others`, `/logout/everywhere` | restricted allowed | account |
| `POST /api/v1/account/password` | restricted allowed | account, credential changes |
| `POST /api/v1/account/policies` | restricted allowed | account |

### Error codes

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Field problems, including password rules |
| 400 | `LINK_INVALID_OR_EXPIRED` | Every token failure, including a wrong email or password at verification; one message, one timing |
| 401 | `AUTHENTICATION_FAILED` | Wrong password, unknown address, disabled, expired unverified: identical |
| 401 | `SESSION_REQUIRED` | No valid session |
| 403 | `CSRF_INVALID` | Missing or wrong token |
| 403 | `EMAIL_NOT_VERIFIED`, `POLICY_ACCEPTANCE_REQUIRED` | Restricted account on an unrestricted endpoint |
| 429 | `RATE_LIMITED` | With `Retry-After`; same for existing and unknown accounts |
| 503 | `TEMPORARILY_BUSY` | No hash permit, or the waiting queue is full |
| 503 | `REGISTRATION_CLOSED` | Registration closed |

### Email templates

`identity.verify` and `identity.expiry-warning` (verification link and "not me" link in fragments, deletion date), `identity.already-registered` (login and reset pages, no token), `identity.reset` (link in fragment), `identity.password-changed` (event, time, what to do; no link with authority). All escape values through the Task 3 escaper and build links only through `EmailLinks` (new fragment option).

### SPA

Routes, each its own chunk: sign-up, login, check-email, verify, forgot, reset, policies, account-security. TanStack Query on `GET /api/v1/session`; a fetch wrapper adds the CSRF header. Forms: email with `autocomplete="username"`, password with `current-password` or `new-password`, paste allowed, an accessible show-password button (`aria-pressed`, label changes with state), code-point counter, passphrase guidance. Verify and reset pages: no third-party resources, `<meta name="referrer" content="no-referrer">`, token read from the fragment, `history.replaceState` at once, memory only, no request until a button press. The restricted banner explains the reason and the deletion date. No new frontend dependency.

## Configuration

All under `buildloft.identity.*`, validated at startup.

| Property | Default | Notes |
|---|---|---|
| `registration.open` | false in production, true locally | Plus approved policies in production |
| `policies.{terms,privacy,age}.version`, `.approved` | placeholder, false | Drafts labelled |
| `minimum-age` | 18 | Provisional (D-10) |
| `password.min`, `.max` | 15, 128 | |
| `hash.memory-kib`, `.iterations`, `.parallelism` | 19456, 2, 1 | Production refuses less |
| `hash.permits`, `.max-waiting`, `.max-wait` | from the benchmark | Not set before it |
| `session.idle`, `.absolute` | 2h, 14d | |
| `token.verify-ttl`, `.reset-ttl`, `.max-live` | 24h, 30m, 5 | |
| `token.keys.*`, `token.current-key`, `token.revoked-keys` | none | Production guard |
| `network.hash-secret`, `network.trusted-proxies` | none | Production guard |
| `recovery.ttl`, `.max-failures` | 15m, 3 | |
| `unverified.expiry`, `.warning-before` | 30d, 7d | D-17 |
| `events.retention`, `.network-key-retention` | 90d, 7d | D-11 |
| `throttle.*` | see below | Provisional |
| `buildloft.email.throttle.*` (Task 3) | see Email allowances | Startup check of 8.16 |

### Thresholds (provisional; revised from 8.6, 8.12 and 3.8)

| Control | Value | Reasoning |
|---|---|---|
| VERIFICATION class per network key | 160 per hour | Acceptance model: 100 sign-ups, 10 repeats, 20 resends = 130; 80 % of the 200 cap |
| Sign-up per address key; resend per address key | 2 and 2 per hour | Sum 4, below the per-recipient cap 5 with one left for the warning |
| PASSWORD_RESET class per network key | 60 per hour | Approved; 80 % of 75 |
| Reset per address key | 4 per hour | Below the per-recipient cap 5 |
| Verify per network key | 300 per hour | 100 users, 10 % wrong password first |
| Login attempts per network key | 600 per 10 minutes | 100 users, 15 % retry |
| Login failures per network key | 100 per 10 minutes | Every user may mistype once |
| Pair failures | 5 per 15 minutes | One person, honest typos |
| Protected mode threshold | 20 failures per hour per account | Far above honest use |
| Credential changes per account | 4 per hour | Below the ACCOUNT_NOTICE per-recipient cap 5 |

## Sensitive data handling

| Data | Where it lives | Never in |
|---|---|---|
| Password | Request memory while hashing; Argon2id hash in `account` | Logs, events, errors, cache, response, `email_message` |
| Token | The email; browser fragment and memory | Database, queue, dead jobs, logs, events, metrics, storage |
| Token identifier | `auth_token`, `email_message.params`, idempotency key | Not a secret |
| Recovery grant value | The browser cookie | Database (hash only), logs, responses other than the cookie |
| Network key | Events (7 days), throttle rows, known networks | Logs, responses |
| Email address | `account`; the Task 3 pending message until it finishes | Logs, events, keys |
| Session identifier | Cookie and session table | Logs, events |

## Error Handling

- Failures of the same kind give identical responses; timing tests set a tolerance.
- The notice failing never undoes a password change (savepoint).
- A failed `enqueue` at sign-up fails the sign-up and leaves nothing behind (one transaction).
- A failed token insert after QUEUED rolls back the whole transaction, including the queued message.
- An obsolete message at render is finished SUPPRESSED, not retried.
- Database unavailable: 500 with the standard envelope; no partial state.
- Residual timing difference between new and existing addresses comes from a few extra statements, against a hash time not yet measured. If the measured difference exceeds the tolerance, the fallback is to move the existence-dependent work into a job so the request does constant work. Held back until a measurement justifies it.

## Testing Strategy

Real PostgreSQL (Testcontainers) for everything that matters; a real embedded server for proxy and cookie behavior; Mailpit for every email; Playwright for the critical browser flows (testing rules); latches to force concurrent orders deterministically, as in Task 3.

| Area | Tests |
|---|---|
| Sign-up | Concurrent same address; equality existing and new (status, body, timing); no session; policy records; closed registration; hashing outside any transaction (pool sampled); inline deletion of an expired account |
| Verification | Pre-registration branches and the honest case; wrong email or password does not consume; double and concurrent use; not me; scanner replay; password-manager form shape |
| Unverified expiry | Deletion time fixed at creation; resends do not extend; one warning across retries and two concurrent runs; deletion versus verification in both orders; sessions, tokens, grants and records removed; pending messages suppressed; re-registration |
| Tokens | Derivation and check; no secret in `email_message`, job payloads, dead jobs, logs, events; five-token cap; throttled enqueue leaves tokens; duplicate delivery; delayed delivery after expiry, retirement, deletion, revocation and removal; rotation; forged and unknown key |
| Reset and change | Recovery sequence (8.15); verification and reset in both orders; two concurrent resets; login and reset race repeated; previous password and sessions refused; policy voiding and re-acceptance; notice isolation under a forced failure; change needs the current password; session rotation |
| Passwords | Shared fixture in both languages; blocklist exact match; no substring rejection; generated and context candidates; rehash; permit pool, waiting queue and refusal; benchmark |
| Sessions | Fixation; cookie attributes; idle and absolute expiry; three logouts; disabled account; version mismatch; anonymous requests create no rows |
| Throttling | Two-window property test; exactness at 10, 25 and 50 concurrent requests; no shared row; class isolation; startup check of 8.16; distributed guessing bound; known networks |
| Network | Real address, IPv4, IPv6 /64, spoofed header, trusted proxy, misconfiguration refused |
| Authorization | Deny by default; restricted allow-list exactly; `EMAIL_NOT_VERIFIED` and `POLICY_ACCEPTANCE_REQUIRED`; no privileged capability |
| Frontend | Component tests per form state; shared fixture; keyboard and screen-reader checks; show-password control; fragment removal; bundle budgets |
| End to end | Mailpit for five emails; Playwright for sign-up to verification, login, reset to recovery login |
| Capacity | Acceptance scenario (100), stress scenario (250), abusive traffic, unrelated request latency |
| Operations | Production guard cases; log capture; secret scan |

## Correctness Properties

### Property 1: No pre-registration takeover

A person who registered an address with a password cannot gain a verified or unrestricted account, or keep access, through the mailbox owner's actions: the owner cannot verify without that password, "not me" removes the account and its sessions, and a reset replaces the password, ends every session and voids the registrant's policy records. **Validates: Requirements 2.2, 2.3, 2.4, 10.7**

### Property 2: A token works exactly once

At most one use of a token succeeds, however many concurrent or repeated submissions, and a redelivered email carries the same link and gains nothing. **Validates: Requirements 2.5, 9.4, 9.6, 9.9**

### Property 3: No usable secret at rest

No database row, queue payload, dead job, log line, event or metric contains a token, a recovery-grant value or a password, and a database copy without the server key cannot produce a valid token. **Validates: Requirements 3.7, 9.1, 9.2, 9.3, 10.3**

### Property 4: Equal answers

For sign-up, login, reset request and resend, the status and body do not depend on whether the address has an account, and the time difference stays within the stated tolerance. **Validates: Requirements 1.3, 2.6, 4.2, 5.1**

### Property 5: Credential change ends access

After a password reset or change, no session, token or recovery grant created under the old credentials version is accepted, including ones created concurrently. **Validates: Requirements 4.5, 5.4, 6.2, 7.4, 7.5, 9.9**

### Property 6: Account state is read, not remembered

A disabled account, a missing account, an unverified account past its deletion time or a changed credentials version is refused on its next request, and authorities come from the account row. **Validates: Requirements 4.8, 7.4, 12.1**

### Property 7: Session lifetimes hold

No session is accepted after its absolute lifetime, however active, and none after its idle timeout. **Validates: Requirements 4.4**

### Property 8: Bounded hashing without a connection

At most N hashes run and at most M requests wait, the wait is bounded, and no database connection or transaction is held while hashing or waiting. **Validates: Requirements 3.5, 3.6, 6.3, 8.2**

### Property 9: Ceilings bound every interval

For a ceiling of L per window w, at most L requests are admitted in any interval of length w, counters are exact per key under concurrency, and no counter row is shared by all requests. **Validates: Requirements 8.1, 8.9, 8.13**

### Property 10: Recovery works through an attack

During protected mode, the browser that completed a reset can log in once within the grant lifetime from any network, every earlier session and the earlier password are refused, and the attacker cannot use the recovery path without completing a reset. **Validates: Requirements 8.4, 8.14, 8.15**

### Property 11: Restricted by default

An authenticated endpoint without an explicit allowance refuses a restricted account; the allow-list is exactly the listed operations. **Validates: Requirements 2.8, 4.6, 10.7, 12.2, 12.3**

### Property 12: Scanners change nothing

No `GET` and no page load changes an account, token, grant or session. **Validates: Requirements 2.1, 2.9**

### Property 13: A request that sends nothing destroys nothing

A request whose email is throttled, suppressed or a duplicate leaves every existing live token unchanged and creates none; issuing a token never retires one of the other purpose. **Validates: Requirements 9.7, 9.8, 9.10**

### Property 14: Anonymous requests are free of state

An anonymous request, including a rejected one, creates no session row. **Validates: Requirements 7.1, 7.2**

### Property 15: Forwarded headers need a trusted proxy

A forged forwarded header from an untrusted source never changes the network key. **Validates: Requirements 8.7, 8.8**

### Property 16: Late email is never a live credential

A message rendered after its token expired, was retired, its account was deleted or its key revoked or removed sends no usable link, and a link that was sent fails at use in those cases. **Validates: Requirements 9.12, 9.13, 9.14**

### Property 17: Email classes do not starve each other

Exhausting the allowance of one email class for an address or a network leaves the other classes available, and an endpoint ceiling is always reached before its class's requester cap. **Validates: Requirements 8.16**

### Property 18: Unverified deletion is exact

An account is deleted only while still unverified and past its deletion time (or by "not me" while unverified); a verification that commits first keeps it; its dependent data goes with it; the address can be registered again. **Validates: Requirements 1.8, 2.7, 2.10, 2.11**

## Security analysis

| Threat | Control | Residual risk |
|---|---|---|
| Pre-registration | Property 1 | None known for this flow |
| Account enumeration | Property 4, identical errors, no auto-login | A small timing difference, measured and sample-limited by throttles |
| Online guessing | 15-character minimum, blocklist, pair limit, protected mode, permits | Passwords outside the list's coverage |
| Distributed guessing | Protected mode | An attacker sharing a known network of the victim is limited by the pair limit only |
| Lock-out as denial of service | No permanent lock, known networks, recovery grant | A new device on an unknown network during an attack waits or resets |
| Credential stuffing | Pair and network limits | Reused breached passwords not on the list; deferred external check |
| Session theft | HttpOnly, Secure, `__Host-`, idle and absolute limits, revocation | A stolen live cookie works until logout, reset or expiry |
| Recovery-grant theft | HttpOnly, Strict, 15 minutes, one use, bound to version | Theft needs control of the resetting browser |
| CSRF | Cookie token and header; SameSite | None known in same-origin deployment |
| XSS | CSP; no secret in storage; React escaping | A script could act as the user during the session |
| Token theft from database or queue | Property 3 | Database and key together; revoke the key |
| Late or stale email | Property 16 | None known |
| Email flooding | Ceilings, per-address limits, Task 3 caps | Soft global cap (DEC-023); one address's VERIFICATION allowance can be used up for an hour |
| Hash-based denial of service | Throttles before hashing, permits, waiting bound | A distributed flood can cause 503s on authentication; it cannot exhaust memory or threads |
| Spoofed client address | Trusted proxy, startup guard | Misconfiguration after adding a CDN; review rule |
| Mass account creation | Ceilings, email caps, unverified expiry | Not solved; handed to Task 14 |
| Attributing an attacker's acceptance to the owner | Property 1, 10.7 | None known |

## Challenges to approved decisions

| Decision | Finding | Outcome |
|---|---|---|
| D-14 option C | Re-entering a 15-character password is friction; password managers fill login-shaped forms more reliably than lone password fields | Verification form carries email and password, show-password control |
| D-16 equal reset limits | Fixed windows double the effective endpoint ceiling | Two-window rule and 80 % margin; reset requester cap 75 |
| D-16 verification cap 200 with endpoint 150 | Same flaw | Endpoint 160 under the new rule |
| D-07 | Deleting known networks at reset defeated recovery | Recovery grant |
| D-02 | Bounded permits alone could still occupy request threads | Bounded waiting queue |
| D-17 | Expiry against re-registration and pending email | Inline deletion; render-time suppression |

No evidence justifies reversing an approved decision.

## Dependencies and changes in implementation (not installed, not created)

| Item | Task (tasks.md) | Why |
|---|---|---|
| `spring-boot-starter-security`, `spring-security-test` (test) | 1 | Pipeline, CSRF, headers, test support |
| `org.bouncycastle:bcprov-jdk18on` | 3 | Required by the Argon2 encoder |
| Spring Session JDBC (Boot 4 starter coordinates confirmed then) | 6 | PostgreSQL sessions |
| Playwright (frontend dev dependency, browser download) | 11 | Critical-flow tests (testing rules) |
| Blocklist resource file | 3 | After the licence check |
| Migrations | 2, 4, 5, 6 | Each with the code that uses it |
| Task 3 additive changes | 5 | ACCOUNT_NOTICE, render-time suppression, fragment links, caps |

No new service, no Redis, no new container.

## Risks and open questions

| Item | Note |
|---|---|
| Hash cost and memory | Unknown until the benchmark (RISK-032) |
| Spring Security 7 and Boot 4.2.1 details | Verified in the first implementation task |
| Shared and mobile networks | Carrier NAT and large colleges can concentrate many users on one key (RISK-031); the stress scenario measures it |
| Blocklist licence | May require a founder decision if no list can be bundled |
| Playwright in CI | Browser download and run time; first use in the project |
| Legal review | Gates open registration in production, not implementation |
| Email provider | Real delivery still deferred (RISK-028) |
