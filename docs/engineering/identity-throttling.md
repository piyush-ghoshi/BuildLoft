# Identity throttling, protected mode and recovery grants

Task 4 subtask 4 (FR-ID-070 to FR-ID-079, FR-ID-174, FR-ID-175, FR-ID-177). Code: `backend/src/main/java/app/buildloft/identity/throttle/`. Migration: `V5__identity_throttling.sql`. Design: [design.md](../../.kiro/specs/identity/design.md) sections "Throttling", "Email allowances", "Recovery after reset", "Thresholds". The endpoints that call these limits arrive with subtasks 7 to 9; until then nothing in the running application is throttled by them.

## Keys

| Key | Input | Notes |
|---|---|---|
| Network key | Client address from the servlet request, after the trusted-proxy rule of subtask 1 | HMAC-SHA256 with `buildloft.identity.network.hash-secret`. IPv4 whole; IPv6 by its /64 prefix; IPv4-mapped IPv6 as IPv4; an IPv6 zone is dropped. A separate prefix per kind. |
| Account key | Normalized email address (`AccountEmail.normalize`) | Same HMAC, own prefix. Computed the same way for addresses with and without an account. |
| Pair key | Account key and network key joined | Never a raw address. |
| Credential-change key | Account identifier | Internal number; not personal data in itself. |

The secret must be at least 32 bytes. Production and staging refuse to start without it. Locally a random secret is created at each start, with a warning, which only resets the counters. Changing the secret in production resets every identity counter and makes every known network unknown (owners then log in through the normal path, or through protected mode rules while an attack is running). No raw address is stored or logged.

## Counting rule (two windows)

A limit of L per window w uses fixed windows aligned to the Unix epoch. A request is admitted only while the count of the current window plus the count of the previous window is below L. Any interval of length w lies inside two consecutive windows, and every admission saw their sum below L, so **at most L requests are admitted in any interval of length w** (FR-ID-174, Property 9). The price is that the penalty can last up to two windows.

- Ceilings (email classes, per address, login attempts, verification, credential changes) count admitted requests only. A refused flood does not extend its own penalty. When a request passes the per-address ceiling and is then refused by the network ceiling, its per-address count is taken back.
- Failure limits (network login failures, pair failures, protected mode) count failures with a plain increment and refuse while the two-window sum has reached L.
- One autocommit statement per check. The conditional upsert refuses inside the statement (`INSERT ... SELECT ... WHERE previous < L ON CONFLICT DO UPDATE ... WHERE count + previous < L`). Counter methods refuse to run inside a transaction, so no row lock outlives one statement.
- A refusal is immediate: `429 RATE_LIMITED` with `Retry-After`. The value is the time until the two-window sum can drop below L again: the next window start if the current window holds fewer than L, otherwise one window later. Nothing sleeps.
- Window starts come from the application clock (UTC), and so does the counter retention cutoff (two of the longest windows, so a full window of margin). Known-network and recovery-grant times come from the database clock.

**Known limit.** A request that computed window k but commits after a request of the same key has already read window k as its previous window can let one boundary interval admit up to (requests of that key in flight at that instant) beyond L. Within one window, counting is exact under concurrency (measured below). The email requester caps sit at least 20 % above the network ceilings partly for this reason (FR-ID-177).

## Limits and their reasoning (provisional, `buildloft.identity.throttle.*`)

Values are revised from the measurements of subtask 12 (shared-network acceptance and stress scenarios). Configuration form: `limit/window`, for example `160/1h`.

| Property | Default | Counts | Reasoning |
|---|---|---|---|
| `verification-class-per-network` | 160/1h | admitted sign-ups and resends together | Acceptance model (8.6): 100 sign-ups, 10 repeats, 5 rejected passwords, 20 resends = 135 per network in 10 minutes; 80 % of the approved VERIFICATION requester cap of 200 |
| `signup-per-address` | 2/1h | admitted | A mistyped first attempt plus one; with resend 2 and the expiry warning it fits the per-recipient cap of 5 |
| `resend-per-address` | 2/1h | admitted | As above |
| `reset-class-per-network` | 60/1h | admitted reset requests | Approved value; 80 % of the reset requester cap of 75 |
| `reset-per-address` | 4/1h | admitted | Below the per-recipient cap of 5 |
| `verify-per-network` | 300/1h | admitted verification completions | 100 users, 10 % with one wrong password first, plus margin |
| `login-attempts-per-network` | 600/10m | admitted login attempts | 100 users with 15 % retries, plus margin for repeated logins |
| `login-failures-per-network` | 100/10m | failures | Every user of the scenario may mistype once |
| `pair-failures` | 5/15m | failures for one account from one network | One person's honest typos |
| `protected-mode` | 20/1h | failures for one account over every network | Far above honest use |
| `credential-changes-per-account` | 4/1h | admitted resets completed and changes (subtask 9) | Below the ACCOUNT_NOTICE per-recipient cap of 5 |
| `known-networks-per-account` | 10 | | Least recently used dropped |
| `known-network-retention` | 7d | | Same as the event network-key retention (D-11) |

Reset completion per network has no designed value yet; subtask 9 adds it with its reasoning.

## Email allowances (FR-ID-177), checked at startup

| Class | Network ceiling (most per hour) | Requester cap | 80 % | Per-address ceilings (most per hour) | System messages per hour | Per-recipient cap |
|---|---|---|---|---|---|---|
| VERIFICATION | 160 | 200 | 160 | sign-up 2 + resend 2 = 4 | 1 (expiry warning) | 5 |
| PASSWORD_RESET | 60 | 75 | 60 | 4 | 0 | 5 |

The application refuses to start when (a) a network ceiling, as its most per sliding hour, exceeds 80 % of the requester cap of its class, or (b) the per-address ceilings plus system messages exceed the per-recipient cap. A ceiling with a window shorter than an hour counts as `limit × ceil(1h / window)`. The approved caps are set in `application.yml` (`buildloft.email.throttle.*`: VERIFICATION 5 / 200 / 500, PASSWORD_RESET 5 / 75 / 300). ACCOUNT_NOTICE is added by subtask 5 (per-recipient rule only; no requester key).

## Protected mode and known networks

When failed logins for one account key over every network reach 20 within the two-window sum, attempts from networks that are not known networks of that account are refused (`429`, scope `protected-mode`) unless they present a usable recovery grant. Known networks (a successful login there in the last 7 days) continue under the pair limit. An unknown address has no account, no known network and no grant, so it is refused exactly like an attacker's network for a real account; counting is identical for both (tested). Protected mode ends when the failures leave the two-window sum (at most two hours after the last of the 20 failures). Reset requests are never refused by protected mode.

**Distributed guessing bound (measured, sequential):** 300 attempts against one account from 300 different networks within 50 minutes led to 20 password verifications; the other 280 were refused before any hashing. Under concurrency the bound is 20 plus the attempts for that account already admitted and still hashing (at most the hashing pool size, 6 per instance, DEC-029). An attacker who shares a known network with the owner (the same NAT) is limited by the pair limit only: 5 per 15 minutes.

## Recovery grant (FR-ID-175)

- Created by a successful password reset (subtask 9): 32 random bytes from `SecureRandom`, sent as cookie `__Host-recovery` (plain `recovery` on local http): HttpOnly, Secure, SameSite=Strict, path `/`, no Domain, Max-Age 15 minutes (`buildloft.identity.recovery.ttl`). Only the SHA-256 of the value is stored.
- Bound to the account and to the credentials version the reset created. A later reset or password change raises the version, so the grant stops working; `forgetCredentialsState` also deletes it.
- One successful use: a single conditional update decides (of 20 concurrent uses exactly one succeeds, 5 rounds). A clearing cookie (Max-Age 0) is sent after use.
- Three failed logins with one grant burn it (`buildloft.identity.recovery.max-failures`).
- It only lets a login attempt pass protected mode for its own account. The network ceilings and the pair limit still apply. No other code reads the cookie; an authenticated endpoint answers 401 and a state-changing request without the CSRF header 403 even with a valid grant (tested).

**Limits, stated plainly.** The grant is bound to whoever holds the cookie, not to a device. This is not cryptographic device binding: a copied cookie value works from another browser or device until it expires (15 minutes), is used, is burned or is invalidated. A second device of the owner on an unknown network has no grant and waits for protected mode to end, or completes its own reset. What the owner gets during an attack is exactly what subtask 9's recovery-sequence test will show (FR-ID-176).

## Retention (Task 3 maintenance thread, bounded batches of 5000)

| Task | Removes |
|---|---|
| `auth-throttle` | Counter rows whose window started more than two of the longest windows ago (2 hours with the defaults) |
| `known-network` | Networks with no successful login for 7 days |
| `recovery-grant` | Grants that expired more than 1 day ago |

## Measurements (local laptop, i5-1035G1, PostgreSQL 18 in Testcontainers; not the host)

`EXPLAIN (ANALYZE, BUFFERS)` at 100,000 rows per table, two runs in one session (the data was just written, so neither is a cold-cache run):

| Statement | Plan | Execution time, run 1 / run 2 |
|---|---|---|
| Counter admit (conditional upsert, existing row) | Insert with conflict update, index scans on `auth_throttle_pkey` | 0.366 / 0.301 ms |
| Counter read (two windows) | Index scan `auth_throttle_pkey` | 0.050 / 0.055 ms |
| Known-network check | Index scan `known_network_pkey` | 0.061 / 0.042 ms |
| Grant consume (conditional update) | Index scans `recovery_grant_pkey`, `account_pkey` | 0.280 / 0.094 ms |
| `auth_throttle` retention select (LIMIT 5000) | Bitmap index scan `auth_throttle_window` | 1.046 / 1.027 ms |
| `known_network` retention select | Index scan `known_network_last_success` | 2.827 / 2.270 ms |
| `recovery_grant` retention select | Index scan `recovery_grant_expires` | 2.773 / 2.502 ms |

Single statements through the application (pool, autocommit, commit included), 1,000 one after another: admit p50 1.27 / p95 2.45 ms for the first 50, p50 1.17 / p95 2.08 ms for the remaining 950; two-window read p50 1.15 / p95 2.04 ms first 50, p50 1.00 / p95 1.92 ms after.

Concurrent requests for one key (limit 20, 5 rounds each, pool of 60; latency includes waiting for the row lock):

| Requests at once | Admitted per round | Refused (5 rounds) | Errors | Latency round 1 (p50 / p95) | Latency rounds 2 to 5 (p50 / p95) | Most sessions waiting on a lock | Deadlocks |
|---|---|---|---|---|---|---|---|
| 10 | 10 each | 0 | 0 | 44.07 / 57.38 ms | 8.44 / 20.25 ms | 0 | 0 |
| 25 | 20 each | 25 | 0 | 13.03 / 35.38 ms | 4.96 / 26.43 ms | 3 | 0 |
| 50 | 20 each | 150 | 0 | 5.32 / 16.13 ms | 10.19 / 33.51 ms | 2 | 0 |

Round 1 of the 10-request size is the first burst after the context started and includes thread start and connection warm-up; it is reported apart, not as a cold database. The lock-waiter count is sampled, so it is a lower bound of the true maximum. Run of 2026-12-19, targeted test run (`ThrottleConcurrencyTest`, `ThrottleQueryPlanTest`).

Two-window property test (`ThrottleServiceTest.noIntervalOfOneWindowEverAdmitsMoreThanTheLimit`): 120 seeded trials, 4,508 arrivals, 356 admitted, highest admissions in any interval of length w equal to L (share 1.00), never above.
