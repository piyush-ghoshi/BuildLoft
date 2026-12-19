# Progress

Status values: NOT STARTED, IN PROGRESS, BLOCKED, IMPLEMENTED, VERIFIED, COMPLETED. A checkbox is not proof; evidence is listed.

| Task | Status | Evidence |
|---|---|---|
| 1 Docs, decision log, steering, preflight | COMPLETED (founder approval 2026-12-18) | Files below; review evidence below; dossier copy hash matches the original |
| 2a Skeleton and conventions | IMPLEMENTED, awaiting founder review | See "Task 2a report" below. Backend 14 tests pass, frontend 6 tests pass, lint clean, build passes. |
| 2b Flyway, Testcontainers, CI, dependency scanning | COMPLETED (all mandatory criteria passed; see criteria table) | See "Task 2b report" below. 20 backend tests pass against real PostgreSQL 18 locally; CI and the dependency scan passed on `main` in GitHub Actions. Two non-mandatory checks were not executed (listed in the table). |
| 2c Performance baseline harness, hosting spike | COMPLETED (founder conditions met 2026-12-18; see Task 2c report) | 8 commits (79421a6, 377ce00, 4188091, 783b380, 1ebb1c3, 8d0b09d, 0d3702e, 08fb6cd) pushed. Performance workflow passed on a Linux runner (3 workflow runs, 5 jobs); gates verified; hosting validation deferred with checkpoints. Founder approved closure 2026-12-18. Not production-ready. |
| 3 Email and background jobs | **COMPLETED** (founder final approval 2026-12-19, DEC-023) | See the Task 3 report and "Task 3 founder review: findings and resolution" below. 201 backend tests pass; CI green on 6571a4f and 7347be6 (CI, dependency scan, Performance). Limitations kept with checkpoints: real provider, multi-instance, larger workloads, database failure, power loss, migration interruption, global throttle accuracy, production hosting validation. |
| 4 Identity | **IN PROGRESS.** Gates 1, 2 and 3 approved (DEC-026, at 8a9cc08). Batch A (subtasks 1, 2, 3) authorized. Subtask 1 COMPLETED (implementation 491ff59; 236 backend tests pass locally; CI, dependency scan and Performance green on 6fd7ac0). Subtask 2 COMPLETED (implementation 660f385; 263 backend tests pass locally; CI, dependency scan and Performance green on 8eb9f93). Subtask 3 COMPLETED (implementation 19fefe3; 296 backend tests pass locally; CI and Performance green on 405f6a8; the dependency scan on 405f6a8 was an infrastructure failure (Maven Central HTTP 429, scanner did not execute) and completed successfully on 95affaf; no blocklist bundled, Option A temporarily per DEC-028). **Batch A COMPLETED (2026-12-19)** and ACCEPTED subject to targeted corrections (DEC-027); corrections IMPLEMENTED (429b5c0, 727473c, 81e5902, 8b47bba; 328 backend tests pass locally; CI on them pending; see "Task 4 Batch A corrections"). Batch B (4, 5, 6) AUTHORIZED, sequential after the corrections. **Subtask 4 IMPLEMENTED** (implementation 9f2882b, migration `V5__identity_throttling.sql`; 380 backend tests pass locally; CI pending; see "Task 4 subtask 4 report"). Batch C not authorized; Batch D waits for approval after Batch C. Evidence by implementation commit and CI commit is in the Batch A table below | .kiro/specs/identity/requirements.md (118 criteria), design.md (18 properties), tasks.md (13 tasks, every criterion mapped); all pass the spec validator. "Task 4 Batch A completed" and the subtask reports below |
| 5 to 18, business stage | NOT STARTED | |

## Task 4 subtask 4 report: throttling, network keys, protected mode, recovery grants (2026-12-19)

**Status: IMPLEMENTED and verified locally; CI not yet run on it.** Requirements 8.1, 8.3, 8.4, 8.5, 8.9, 8.10, 8.13, 8.14, 8.16 (FR-ID-070, 072 to 074, 078, 079, 174, 175, 177); Properties 9, 10 and 17. Detail, limits with reasoning and measurements: [identity-throttling.md](engineering/identity-throttling.md).

- **Implementation commit:** 9f2882b. Migration `V5__identity_throttling.sql` (`auth_throttle`, `known_network`, `recovery_grant`), SHA-256 `a85e4375312b9a8da8365fcd098473c29d12660cecfaa9ea94ba990486487b6f`, pinned in `PushedMigrationsTest` in the same commit. V1 to V4 unchanged. No new dependency.
- **Code:** `identity/throttle/` (`NetworkKeyResolver`, `ThrottleRepository`, `ThrottleService`, `KnownNetworks`, `RecoveryGrants`, `EmailAllowances`, `RateLimitedException`, `LoginAdmission`, `ThrottleConfiguration`); `IdentityProperties` (throttle, recovery, network hash secret); `IdentityProductionGuard` (secret required in production and staging, at least 32 bytes everywhere); `application.yml` (VERIFICATION requester cap 200, PASSWORD_RESET 75; global caps unchanged).
- **Outside the obvious scope, kept with reason:** `.github/workflows/performance.yml` exports a per-run random `BUILDLOFT_IDENTITY_NETWORK_HASHSECRET`, because the performance job starts the jar in STAGING, which now refuses to start without it (nothing stored in Git). `EmailConcurrencyMeasurementTest` sets `buildloft.identity.throttle.verification-class-per-network=8/1h`, because it lowers the VERIFICATION requester cap to 10 and the FR-ID-177 startup check would otherwise refuse the context; its Task 3 assertions are unchanged.
- **Tests:** targeted run 90 tests (13 classes) pass; full `mvnw -B -ntp clean verify`: **380 tests, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS, 6 min 23 s** (JDK 21.0.13, PostgreSQL 18 in Testcontainers). New: `ThrottleServiceTest` (19), `RecoveryGrantTest` (10), `NetworkKeyResolverTest` (8), `ThrottleSettingsTest` (7), `ThrottleConcurrencyTest` (2), `ThrottleHttpTest` (2), `ThrottleQueryPlanTest` (1); `IdentityStartupGuardTest` +3.
- **Two-window property (8.13):** 120 seeded trials, 4,508 arrivals with boundary bursts, 356 admitted; no interval of length w ever held more than L; the bound was reached (share 1.00).
- **Concurrency (limit 20, 5 rounds each):** 10 at once admitted 10, 25 admitted 20, 50 admitted 20, every round; 0 errors, 0 deadlocks; p95 latency after the first round 20 / 26 / 34 ms. Failure counts exact at 10, 25, 50; refused sign-ups gave back their per-address count.
- **Distributed guessing (8.5):** 300 attempts from 300 networks in 50 minutes: 20 password verifications, 280 refused by protected mode before hashing; the owner's known network still passed under the pair limit; protected mode ended when its window passed. Sequential; under concurrency add the attempts already admitted and hashing (at most 6 per instance).
- **Recovery grant:** 20 concurrent uses, exactly 1 success (5 rounds); expiry, other account, credentials-version change and invalidation all refuse; third failure burns it; cookie `__Host-recovery` HttpOnly, Secure, SameSite=Strict, path `/`, no Domain, Max-Age 900, clearing cookie Max-Age 0; an authenticated endpoint answers 401 and a CSRF-less POST 403 with a valid grant, and nothing consumed it; value absent from logs and from every database column (only SHA-256 stored). Browser binding is by cookie only, not cryptographic device binding (documented).
- **Performance:** `EXPLAIN ANALYZE` at 100,000 rows: upsert 0.37 / 0.30 ms, two-window read 0.05 ms, known-network check 0.06 / 0.04 ms, grant consume 0.28 / 0.09 ms, all on primary keys; retention selects 1.0 to 2.8 ms for 5,000 rows on their indexes. Single statements through the pool p50 about 1.2 ms, p95 about 2.1 ms. Two executions after the data was written, so neither is a cold cache.
- **Security findings:** (1) the two-window bound can be exceeded at a window boundary by the requests of one key whose clock read fell in the earlier window but which committed after a request of the later window read it; within a window counting is exact; covered by the 20 % margin of FR-ID-177 (documented). (2) RISK-027 stays open until the sign-up, resend and reset endpoints call these limits before `enqueue` (subtasks 7 to 9). (3) Changing the network secret resets all counters and known networks (documented in `.env.example`).
- **Deviations from the design (for founder acceptance):** (1) `recovery_grant.created_at` and indexes on `recovery_grant(account_id)` and `known_network(last_success_at)` added beyond the design table, for invalidation and retention. (2) The Task 3 Java defaults for requester caps (20 and 10) are unchanged; the approved 200 and 75 are set in `application.yml`, so `EmailPropertiesTest` keeps its assertions. (3) Credential changes are keyed by account identifier, not account key. (4) A presented usable grant is consumed on any successful login, not only in protected mode ("mark a presented grant used"). (5) A `THROTTLED` or `PROTECTED_MODE_TRIGGERED` event is recorded once per key and window, when the limit fills, not per refusal. (6) A refusal's Retry-After may cover two windows (conservative). (7) Reset completion per network has no designed value; deferred to subtask 9.
- **Open issues:** none blocking. Thresholds remain provisional until subtask 12.
- **Elapsed:** agent wall clock 23:21 to 23:37 local time (about 15 min) (resuming interrupted work: review, targeted tests, full build, docs). Not comparable with the 12-hour estimate.

## Task 4 Batch A corrections (2026-12-19)

**Status: the DEC-027 corrections are IMPLEMENTED and verified locally; CI not yet run on them.** Email normalization was corrected earlier (429b5c0, V4). The three below finish the list. Nothing from subtasks 4, 5 or 6 was started.

| Correction | Behavior now | Implementation commit | Tests |
|---|---|---|---|
| Weak hashing parameters (DEC-027 item 7) | Argon2id parameters below 19456 KiB, 2, 1 (salt 16, hash 32) refuse startup in PRODUCTION, STAGING and LOCAL (local and default profiles, `spring-boot:run`), naming the property; `PasswordConfiguration` checks again. The benchmark asserts the floor. Reduced parameters exist only in the test-source helper `IsolatedWeakHashing` (explicit opt-in, refused outside LOCAL, absent from the jar). No existing test used reduced parameters, so none was marked | 727473c | `IdentityStartupGuardTest.everyEnvironmentRefusesArgon2idParametersBelowTheApprovedFloor` (replaces the production-only test; local is now refused); `IsolatedWeakHashingTest` (4: opt-in refused in PRODUCTION and STAGING, LOCAL opt-in, hasher refused without the guard, no weak path in application code); `PasswordHashingIntegrationTest.theRealApprovedConfigurationHashesVerifiesAndDetectsWeakerHashes`; `UntrustedProxyTest.theRealApplicationRefusesReducedHashingParametersInTheDefaultProfileAndInStaging` (real application start) |
| CSRF SameSite=Strict (DEC-027 item 2) | Unchanged. Verified at the HTTP level: **no required flow needs Lax.** SPA contract recorded (re-read the cookie before each state-changing request; refetch the session after login and logout; on `CSRF_INVALID` refetch and retry once). Follow-up cases for subtasks 6 and 11 are in [security.md](engineering/security.md) | 81e5902 (tests only) | `CsrfCompatibilityTest` (7, real embedded server); `CsrfConfigurationTest` +2 (Spring Security 7 authentication replaces the token in the same response; logout clears it). **Not browser-verified**; Playwright is subtask 11 |
| Malformed forwarded addresses (DEC-027 item 3) | From a trusted proxy, an `X-Forwarded-For` value that is not exactly an IPv4 or IPv6 literal, or a header with no address, gets `400 BAD_REQUEST` (standard error body, security headers) before anything else runs. Syntax check only, no DNS. Chains: only Caddy's right-most entry counts. Untrusted clients: forwarded headers still ignored | 8b47bba | `ForwardedAddressTest` (5, raw sockets, IPv4 and IPv6 sockets: valid IPv4, IPv6, mapped; chains; `unknown`, host names, `localhost`, port, brackets, zone, garbage, 3,000-character value, empty, blank, commas, duplicate header); `UntrustedProxyTest.malformedOrEmptyForwardedValuesFromAnUntrustedClientAreIgnoredNotRefused`; `TrustedProxiesLiteralTest` (3, including 2,000 random IPv6 addresses in full and compressed form against the JDK parser) |

- **Finding (fixed in 8b47bba):** Tomcat's CIDR proxy matching (`NetMaskSet.contains(String)`) calls `InetAddress.getByName` on every forwarded value, so a host name in `X-Forwarded-For` from the trusted proxy triggered a DNS lookup before any application code ran, and a name resolving to the proxy's address was treated as the proxy. The proxies are now given to Tomcat as an exact regular expression, which never resolves. `TrustedProxies.parse` (configuration) also had a narrow path to a lookup (a value such as `.:1` passed its loose IPv6 pattern); it now uses the same strict syntax check.
- **Finding (documented):** `csrf.spa()` sets a new CSRF cookie on every response to a request without one, including static files. Harmless for CSRF; relevant when static cache headers are settled (open since Task 2c), because shared caches do not store responses with `Set-Cookie`.
- **Open decision:** a request from the trusted proxy with no `X-Forwarded-For` header at all keeps the proxy's address (unchanged). Refusing it would also refuse proxy-originated health checks. Caddy always sends the header.
- **Changed test expectation, with reason:** `TrustedProxyCustomizerTest` now expects the exact-address pattern instead of CIDR blocks (deliberate behavior change above) and checks that near-miss addresses do not match.
- **Local verification:** `mvnw -B -ntp clean verify` (the CI goal) on the final tree: **328 tests, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS, 6 min 11 s** (JDK 21.0.13, PostgreSQL 18 in Testcontainers). The intermediate commits 727473c and 81e5902 were not built on their own.
- **Performance:** not measured. The new filter does one request-attribute lookup on requests that did not come through a proxy, and one syntax check plus a set lookup on forwarded requests. No k6 run was made; the next subtask's measurements cover the same path.
- **Elapsed:** agent wall clock 09:37 to about 10:07 local time (about 30 min) for these three corrections, including the 6-minute full build. Not comparable with human engineering estimates.
- **CI before these corrections:** CI on 429b5c0 failed once in the backend test step (run 50435664818). Its logs were not readable without authentication. The failure did not reproduce locally (`verify` 304/304, the suite in reverse order, and 10 random-order repetitions). CI passed on eeaca91 (run 50439718939; same tree plus a CI step that annotates failed tests). It is an unexplained one-off and is being watched; the new "Annotate failed tests" step will name any failing test next time.

## Task 4 Batch A founder review (2026-12-19)

**Status: Batch A ACCEPTED subject to targeted corrections (DEC-027); corrections IN PROGRESS. Batch B (subtasks 4, 5, 6) AUTHORIZED, to run sequentially after the corrections. Batch C not authorized.**

- DEC-027: departures reviewed. Approved: 404 for unmapped paths, exact trusted proxy addresses (externalized), password NFKC normalization, the 4,096-unit pre-normalization limit, the security event account index. Approved provisionally: CSRF cookie SameSite=Strict, compatibility to be verified. Revised: email normalization (keep the accepted local-part casing for delivery, appended migration, V3 unchanged) and weak hashing parameters (minimum enforced everywhere except explicitly isolated automated tests; at least one integration test with the real configuration). CI evidence rule adopted (table below).
- DEC-028: password blocklist Option A temporarily; Option D preferred later; release requirement before public registration ([mvp-scope.md](mvp-scope.md) G1, RISK-033).
- DEC-029: hashing limits N=2, M=4, W=2 s confirmed provisionally as development-machine values; RISK-032 stays open.

## Task 4 Batch A completed (2026-12-19)

**Status: Batch A (subtasks 1, 2, 3) COMPLETED; awaiting founder review and approval of Batch B (subtasks 4, 5, 6).** Detail is in the three subtask reports below; this section only summarizes.

Evidence rule (DEC-027): the implementation commit is listed apart from the later commit on which GitHub Actions ran. The later run counts because its tree is the implementation tree plus documentation only. Infrastructure failures are listed apart from application failures and security findings; a scan that did not execute is incomplete until a successful run.

| Subtask | Implementation commit | Commit CI ran on (implementation plus docs only) | Application workflows | Dependency scan |
|---|---|---|---|---|
| 1 Security foundation | 491ff59 | 6fd7ac0 | CI 50414094238 SUCCESS, Performance 50414094151 SUCCESS | 50414094394 completed SUCCESS on 6fd7ac0: no known findings reported by the completed dependency scan at the time of execution |
| 2 Account schema, security events, current account | 660f385 | 8eb9f93 | CI 50418311390 SUCCESS, Performance 50418311386 SUCCESS | 50418311564 completed SUCCESS on 8eb9f93: no known findings reported by the completed dependency scan at the time of execution |
| 3 Password policy, blocklist, Argon2id benchmark | 19fefe3 | 405f6a8 (CI, Performance); 95affaf (dependency scan, CI again) | CI 50426007701 SUCCESS and Performance 50426007755 SUCCESS on 405f6a8; CI 50426919989 SUCCESS on 95affaf | 50426008044 on 405f6a8: INFRASTRUCTURE failure (Maven Central HTTP 429 while generating the SBOM; the scanner did not execute; incomplete, not a finding). 50426920188 on 95affaf (tree = 19fefe3 plus docs only): completed SUCCESS, no known findings reported by the completed dependency scan at the time of execution |

- **Migration:** `V3__identity_accounts.sql` (subtask 2), pinned and append-only. Subtasks 1 and 3 added none.
- **Dependencies added:** `spring-boot-starter-security`, `spring-security-test` (test scope), both managed by Spring Boot 4.2.1; `org.bouncycastle:bcprov-jdk18on` 1.87 (pinned).
- **Backend tests:** 201 (end of Task 3) to 236, 263, then 296; 0 failures, 0 skipped.
- **Founder decision on the blocklist (was open):** Option A temporarily, Option D preferred later, release requirement before public registration (DEC-028; [password-blocklist.md](engineering/password-blocklist.md)). Hashing limits N=2, M=4, W=2 s confirmed provisionally as development-machine values (DEC-029; [password-hashing.md](engineering/password-hashing.md)).
- **Deviations pending founder acceptance:** listed under "Deviations from the design" in each subtask report (subtask 1: 7, subtask 2: 7, subtask 3: 8).
- **Elapsed time:** the planning estimate was 32 hours of human engineering for Batch A. Observed agent elapsed time (wall clock of automated execution) was about 41 min (subtask 1), 22 min (subtask 2) and 59 min (subtask 3), plus a few minutes of CI wait per push. These are not comparable measures: agent wall-clock time excludes human review, decisions and rework, so it says nothing about the accuracy of the estimate.
- **Operational issue:** the execution agent's `git push` was blocked by the environment every time; the orchestrator pushed each increment under the founder's authorization.
- **Next (at report time):** founder review of this batch and the blocklist decision. Superseded by the founder review above (DEC-027).

## Task 4 subtask 3 report: password policy, blocklist, measured Argon2id hashing (2026-12-19)

**Status: COMPLETED (2026-12-19).** Implementation commit 19fefe3. CI and Performance green on 405f6a8; dependency scan green on the re-run on 95affaf (run 50426920188), with CI also green there (run 50426919989). The tasks.md checkbox is left to the orchestrator.

(Original status at report time: IMPLEMENTED, verified locally; CI and Performance green, dependency scan pending re-run.)

**GitHub Actions on 405f6a8** (`origin/main`; subtask 3 commits 70358b8, 19fefe3, 26239a0 and 405f6a8 pushed):
- CI run 50426007701: SUCCESS (backend on Java 21 with PostgreSQL through Testcontainers; frontend).
- Performance run 50426007755: SUCCESS.
- Dependency vulnerability scan run 50426008044: FAILURE, from infrastructure, not a vulnerability finding. The "Maven dependency SBOM" job failed in "Generate CycloneDX SBOM" because Maven Central answered HTTP 429 (rate limit) for `org.springframework.boot:spring-boot-starter-parent:pom:4.2.1` ("Non-resolvable parent POM ... HTTP Status: 429"), so OSV-Scanner was skipped. The scan did not execute and was incomplete until the successful run on 95affaf below. The scan passed on the previous commit 8eb9f93 (run 50418311564).
- Dependency vulnerability scan re-run on 95affaf (the next push, documentation only): run 50426920188 SUCCESS; CI run 50426919989 SUCCESS. **One founder decision is needed: no password blocklist could be bundled** (details below and in [password-blocklist.md](engineering/password-blocklist.md)).

**Requirements:** FR-ID-020 (3.1), FR-ID-021 (3.2), FR-ID-022 (3.3), FR-ID-023 (3.4, selection record written; list not bundled), FR-ID-024 (3.5), FR-ID-025 (3.6), FR-ID-026 (3.7), FR-ID-027 (3.8); FR-ID-154 (14.5, the hash-parameter check); FR-ID-155 (14.6, one dependency from the design).

**What exists (`app.buildloft.identity.password`):**
- `PasswordText`: NFKC normalization, code point count, case folding (upper then lower case in the root locale, then NFKC), detection of ASCII controls and unpaired surrogates. Inputs over 4,096 UTF-16 units are refused as too long before normalizing (NFKC composes at most four code points into one, so such input can never be 128 or fewer).
- `PasswordPolicy`: `checkFormat` (length and characters, the part the frontend shares) and `check` (adds exact-match candidates on the normalized, folded password: blocklist, full email address, local part, domain, service names plus the host of `buildloft.public-base-url`, and `PredictablePasswords`). No substring rule. One generic message for every guessability refusal; messages take the configured lengths. Nothing logs or carries the password.
- `PredictablePasswords`: a unit of one to four code points repeated across the whole password (a final partial unit counts), and forward or backward walks, with wrap-around, of digits, letters, keyboard rows (letters only, with punctuation, swept), the shifted digit row and keyboard columns.
- `PasswordBlocklist`: optional resource (`buildloft.identity.password.blocklist`, default `classpath:identity/password-blocklist.txt`, absent); comments, byte order mark, invalid UTF-8 (fails loudly), the same normalization and the 15 to 128 filter.
- `PasswordHasher`: Spring Security `Argon2PasswordEncoder` with explicit parameters from `buildloft.identity.hash.*` (19456 KiB, 2, 1, salt 16, hash 32); NFKC before hashing and verifying; `needsRehash` from the stored parameters (memory, iterations, salt, hash length, variant, version); malformed or absurd stored hashes never reach the encoder; refuses to run inside a transaction or with a bound connection.
- `HashPermits`: fair semaphore of N, at most M waiting, wait bounded by W; immediate refusal when the queue is full, refusal at W, interrupt handling; refusals are `PasswordHashingBusyException` (503 `TEMPORARILY_BUSY`), a `RetryLaterException` that `GlobalExceptionHandler` answers with `Retry-After`.
- `IdentityProperties.Password` (min 15 and max 128 code points, floors enforced; blocklist location; service names) and `IdentityProperties.Hash` (Argon2 parameters, N=2, M=4, W=2 s, Retry-After 5 s); `IdentityProductionGuard` refuses parameters below the floor in production; elsewhere they start with a warning.
- Shared fixture `shared/fixtures/password-policy.json` (33 cases: 15/14, 128/129, empty, untrimmed spaces, emoji and ZWJ sequences, combining marks that compose, full-width forms, a ligature that expands, a compatibility expansion to 144, Devanagari, mixed scripts, 10,000 and 4,097 units, NUL, tab, CR, LF, U+001F, U+007F, unpaired and reversed surrogates, an allowed C1 control). Counts cross-checked with .NET's NFKC as well as Java's.
- Benchmark harness `PasswordHashBenchmark` (test source, run by name only; levels, limit and blocklist modes).

**Dependency:** `org.bouncycastle:bcprov-jdk18on` 1.87, pinned because Spring Boot 4.2.1 does not manage it; 1.87 is the latest release on Maven Central (metadata updated 2026-11-11); an OSV query on 2026-12-19 returned no known findings for it, and the completed dependency scan on 95affaf (run 50426920188) reported no known findings at the time of execution. This does not mean no vulnerabilities exist. `mvnw dependency:tree` before and after differ by exactly one line: `+- org.bouncycastle:bcprov-jdk18on:jar:1.87:compile` (no transitive artifacts). No migration.

**Blocklist (FR-ID-023): not bundled.** Candidates checked from primary sources: the NCSC top 100,000 list (blog page removed, file URL 404, National Archives copy refused automated retrieval; licence of the file not confirmed; 329 usable entries, 306 not covered by the generated rules); Have I Been Pwned Pwned Passwords (permissive terms, maintained, but hashes only, so the 15 to 128 filter cannot be applied and the set cannot be bundled); SecLists Xato file (repository MIT, but the original release limits the data to academic and research use; 10,898 usable entries, about 0.7 MiB; contains name- and phone-like personal data); Pwdb (MIT from a compiler of breached credentials, unmaintained since 2020; 5,328 usable entries); Probable-Wordlists (CC BY-SA, breach-derived). Options A to E for the founder are in the record; recommendation: keep none for now and decide before open registration.

**Benchmark (FR-ID-027), full tables in [password-hashing.md](engineering/password-hashing.md).** i5-1035G1, 4 cores and 8 threads; WMI 991 MHz, `% Processor Performance` medians 225 to 248 % (about 2.2 to 2.5 GHz effective); JDK 21; one fresh JVM per level; two sets with the default 3 GiB heap limit and one with 512 MiB.

| Concurrent hashes | Cold first round (ms) | Warm p50 / p95 (ms), sets A, B | Throughput (/s) | Process CPU (cores) | Process private bytes peak (MiB), default heap; 512 MiB heap | Unrelated GET p95 (ms) baseline to during, A, B | Connections held |
|---|---|---|---|---|---|---|---|
| 1 | 327, 350 | 52 / 73, 47 / 64 | 18.2, 20.3 | 1.7 | 538, 522; not run | 5.5 to 10.9, 7.2 to 8.5 | 0 |
| 2 | 408, 501 | 60 / 88, 62 / 106 | 30.3, 28.5 | 2.9 | 634, 659; 615 | 6.9 to 17.0, 5.4 to 18.6 | 0 |
| 4 | 628 to 675, 499 to 507 | 103 / 152, 120 / 196 | 35.2, 30.2 | 4.5 to 4.9 | 1363, 1673; 745 | 8.8 to 22.7, 5.9 to 40.0 | 0 |
| 8 | 587 to 612, 718 to 796 | 212 / 291, 199 / 281 | 32.1, 33.7 | 5.0 to 5.8 | 1688, 1756; 778 | 6.8 to 84.8, 6.3 to 87.3 | 0 |

Each running hash allocates 19.8 MiB (thread allocation counter). Limit behavior with N=2, M=4, W=2 s: a burst of 6 all succeed (max 315 to 331 ms); bursts of 12 and 24 serve 6 and refuse the rest at once (within 4.6 ms); with W=100 ms, waiters are refused after 104 to 113 ms. **Chosen: N=2, M=4, W=2 s** (largest N with hash p95 at most 150 ms here; N=4 adds 0 to 16 % throughput for about twice the p95 and twice the effect on unrelated requests; never above the host core count, which is unknown; M=2N; W only acts on multi-second stalls). Not extrapolated to any server.

**Tests:** full suite `mvnw clean test`: **296 tests, 0 failures, 0 skipped, 4 min 36 s** (was 263). New: `PasswordPolicyFixtureTest` (3: the shared fixture, rule values, no trimming), `PasswordPolicyTest` (10: email, local part and domain exact and folded; no substring refusal; service names and the public host; blocklist exact match after folding; repeated units 1 to 4 and not 5; sequences forwards, backwards and wrapped; ordinary passphrases; one generic message; 500 seeded random passphrases accepted and 500 random sequence walks refused), `PasswordBlocklistTest` (3), `PasswordHasherTest` (4: format, unique salt, lengths, NFKC equivalence, rehash on weaker stored and on raised configured parameters, malformed hashes), `HashPermitsTest` (6: queue full refused at once with 503 and Retry-After, wait timeout, zero queue, interrupt, release on exception, seeded random-burst property test for Property 8), `PasswordHashingIntegrationTest` (4, real PostgreSQL: defaults, refusal inside a transaction, zero active connections sampled while N+M callers hash, no password, normalized form or hash in DEBUG logs). Changed: `IdentityPropertiesTest` (+1 test, +9 refusal cases), `IdentityStartupGuardTest` (+1), `GlobalExceptionHandlerTest` (+1 test and a probe), `CsrfConfigurationTest` (constructor takes the two new records; no expectation changed). The benchmark is not in the suite. Frontend unchanged, so frontend checks were not rerun; the fixture is not yet read by the frontend (subtask 10).

**Security findings:** passwords, their normalized form and hashes do not appear in logs, exceptions or events (log-capture test at DEBUG, including the transaction refusal and a malformed hash). Stored hashes with absurd costs are treated as malformed, so a corrupted row cannot make one verification exhaust memory. Hash parameters are refused below the floor in production. The accepted Bouncy Castle asymmetry is documented. Hashing holds no connection by construction, and the guard turns a wrong call order into a test failure.

**Performance findings:** see the benchmark. The application process grows with concurrent hashes when the heap limit is large (up to about 1.3 GiB above idle at 8 concurrent hashes with a 3 GiB limit, 360 MiB with a 512 MiB limit), so the deployment must set the heap explicitly. The first hash after start costs 330 to 800 ms.

**Deviations from the design, with reasons:** (1) No blocklist bundled (FR-ID-023 stop rule). (2) The password is NFKC-normalized before hashing, not only before counting, so equivalent input from different keyboards verifies. (3) Inputs over 4,096 UTF-16 units are refused before normalization (a bound on work; the outcome is the same as the count rule). (4) `needsRehash` is our own comparison of the stored parameters, because the library's `upgradeEncoding` ignores salt and hash length and throws on malformed input. (5) Below-floor parameters are allowed outside production with a warning (the design only says production refuses). (6) Service-name candidates include the public base URL host. (7) `RetryLaterException` was added to the common error package so subtask 4's 429 answers can reuse the `Retry-After` handling. (8) Letters-only keyboard rows were added to the generated sequences after a test showed `qwertyuiopqwertyuiop` was not caught.

**Open issues and decisions:** (a) Founder: blocklist option A to E. (b) Subtask 12: burst tolerance with M=4 (more than 6 simultaneous hash requests get 503); raise M, not N, if the shared-network scenario shows legitimate refusals. (c) Hosting validation: repeat the benchmark with the host's cores and heap limit (RISK-032).

**Elapsed:** 06:03 to about 07:05 local time (about 1 hour), including about 20 minutes of benchmark runs, 5 minutes of full-suite run and the licence research.

**Recommended next step:** the founder's review of the Batch A report (subtasks 1 to 3) and the blocklist decision (options in [password-blocklist.md](engineering/password-blocklist.md)). Batch B (subtasks 4, 5, 6) is not authorized yet.

## Task 4 subtask 2 report: account schema, security events, current account (2026-12-19)

**Status: COMPLETED (2026-12-19).** Implementation commit 660f385 was pushed with the report commits; `origin/main` = 8eb9f93. GitHub Actions on 8eb9f93 all succeeded: CI run 50418311390, Dependency vulnerability scan run 50418311564, Performance run 50418311386. The tasks.md checkbox for task 2 is checked.

(Original status at report time: IMPLEMENTED, verified locally; the agent environment refused `git push`, so the push and CI happened afterwards.)

**Requirements:** FR-ID-002 (1.2), FR-ID-110 (10.1), FR-ID-111 (10.2), FR-ID-113 (10.4), FR-ID-114 (10.5), FR-ID-115 (10.6, configuration part), FR-ID-130 (12.1), FR-ID-133 (12.4, skeleton), FR-ID-140 (13.1), FR-ID-141 (13.2), FR-ID-142 (13.3, nothing built: method and time live in the session, subtask 6), FR-ID-143 (13.4).

**What exists:**
- Migration `V3__identity_accounts.sql` (SHA-256 with LF line endings `4d9629c20e650a485b5cff404b2a9fd091ee01ce6a1f98b6557c3b16bb9a75c4`, pinned in `PushedMigrationsTest`). V1 and V2 untouched.
- `account`: the columns of the design, no role, capability or profile column. Uniqueness is a plain unique constraint on `email_normalized`; a check keeps every stored value lowercase ASCII without whitespace, 3 to 254 characters, with a local part, so the constraint is case-insensitive. Checks: a verified account has no deletion time; an unverified account always has one; state is ACTIVE or DISABLED; credentials version not negative. Partial indexes for the expiry-warning and unverified-deletion selections of subtask 8.
- `policy_record` (primary key account, kind, version; cascade), kinds TERMS_ACCEPTED, PRIVACY_NOTICE_ACKNOWLEDGED, AGE_ELIGIBILITY_CONFIRMED in a named check that a later migration can widen.
- `security_event` with no free-text column (type name format check, 32-byte network key check), account link `ON DELETE SET NULL`, indexes on time, on time where a key is present, and on the account link.
- `identity.account`: `Account` (row, `toString` omits address and hash), `AccountState`, `AccountEmail.normalize` (Task 3 validator, then the whole address lowercased), `AccountRepository` (`insertUnverified` with `ON CONFLICT DO NOTHING` and the deletion time from the database clock, `findById`, `findByEmail`), `CurrentAccount` (identifier, state, email verified, policy pending, deletion time while unverified; `unrestricted()`).
- `identity.policy`: `PolicyKind`, `PolicyRecord`, `PolicyRecordRepository`.
- `identity.event`: `SecurityEventType` (the events of 10.1 plus the notice failure of the design), `SecurityEventRecorder`, `SecurityEventRepository`, and two `RetentionTask` beans (`security-event` 90 days, `security-event-network-key` 7 days, batch 5000).
- `IdentityProperties` extended with `policies.{terms,privacy,age}.{version,approved}` (default `draft-placeholder`, not approved; the placeholder cannot be approved) and `events.{retention,network-key-retention,batch-size}` (90d, 7d, 5000; validated at startup).
- Test source: `identity.support.TestAccounts` creates unverified, verified, policy-pending and disabled accounts (no password and no sign-in yet: subtasks 3 and 6).

**Tests:** full suite `mvnw clean test`: 263 tests, 0 failures, 0 skipped, 4 min 23 s (was 236). New: `AccountSchemaTest` (13: case variants, database refusal of duplicates and non-normal forms including the 254 and 255 character boundary, 16 concurrent sign-ups in four letter cases create one row, both deletion-time checks, states and version, database-clock deletion time, repository refuses unnormalized input without echoing it, exact column lists, policy records, placeholder drafts, cascade and SET NULL with the address free again, transaction rollback of account plus records, helper states and `CurrentAccount`), `SecurityEventTest` (8: content, scan of every event type for address and hash, key length in Java and in the database, transaction boundaries, 90 and 7 day retention through the real `JobMaintenance`, bounded deletion and bounded key clearing at 105,000 rows, defaults), `AccountTypesTest` (3), `IdentityPropertiesTest` (2), `IdentityQueryPlanTest` (1). Changed: `PushedMigrationsTest` (V3 pin), `CsrfConfigurationTest` (constructor call takes the two new nested records; no expectation changed).

**Transaction boundaries (verified by tests):** repository and recorder statements join the caller's transaction and run in autocommit otherwise. An account and its policy records roll back together; an event inside a transaction is invisible to another connection until commit and disappears on rollback; an event outside a transaction is visible at once. Each retention batch is one autocommit statement.

**Performance (`EXPLAIN (ANALYZE, BUFFERS)`, 100,000 accounts and 122,000 events, PostgreSQL 18 in the compose container, scratch database `buildloft_scratch_s2` dropped afterwards; i5-1035G1 at 991 MHz).** Cold = first query in a new connection after `docker restart` (shared buffers empty; the Docker VM's file cache was not cleared). Warm = two later runs.

| Query | Plan | Cold execution (planning) | Warm execution, 2 runs |
|---|---|---|---|
| Account by email | Index Scan `account_email_unique` | 0.428 ms (3.35 ms) | 0.118, 0.109 ms |
| Account by id | Index Scan `account_pkey` | 0.059 ms (0.14 ms) | 0.082, 0.059 ms |
| Event retention select (5,000 of 6,000 expired) | Bitmap Index Scan `security_event_occurred` | 3.43 ms (1.45 ms) | 1.47, 1.16 ms |
| Network-key select (5,000 of 6,000 due) | Bitmap Index Scan `security_event_network_key` | 7.12 ms (2.24 ms) | 3.09, 1.51 ms |
| Full delete batch (5,000 rows, rolled back) | as above, then `security_event_pkey` | not measured cold | 6.19, 4.73 ms |
| Full key-clearing batch (5,000 rows, rolled back) | as above, then `security_event_pkey` | not measured cold | 77.8, 74.5 ms |

The test container run printed the same plans (all buffer hits, 0.04 to 1.9 ms). The key-clearing batch is the slowest statement: it writes 5,000 new row versions and their index entries, so its row locks last about 75 ms per batch. That is acceptable for a background task that touches only rows older than 7 days.

**Security findings:** no secret, address or hash in logs or exceptions from the new code (the repository's refusal message omits the address; `Account.toString` omits address and hash). Events cannot hold free text. The network key is stored only as a 32-byte value and nothing reads it yet. No endpoint was added, so the endpoint-rule test is unchanged. The no-role column scan of `NoPrivilegedCapabilityTest` now covers the three new tables and passes.

**Deviations from the design, with reasons:** (1) The whole address is lowercased, local part included; the design says "case-insensitive" without naming the method, and storing one form makes the plain unique constraint sufficient. The email is then sent to the lowercased address. (Revised by DEC-027: V4 adds `email_delivery`, the accepted local-part casing with the domain lowercased, and every account message goes there; `email_normalized` stays the lookup key.) (2) An extra check: an unverified account must have a deletion time (FR-ID-016 says it is fixed at creation; the check makes omission impossible). (3) An extra index `security_event_account`: without it each account deletion scans the event table to set the link to NULL. (4) The network-key partial index is on `occurred_at` (the column the clearing selects by) with `network_key IS NOT NULL` as its predicate. (5) The event type is checked for format only in the database; the Java enum is the list, so a new type needs no migration. (6) `credentials_version` starts at 0. (7) `TestAccounts` uses a 30-day expiry constant until subtask 7 adds `unverified.expiry`.

**Open issues:** none blocking. Subtask 6 decides how `CurrentAccount` is exposed to controllers. The `GET /api/v1/policies` endpoint and the draft label in the interface belong to later subtasks.

**Elapsed:** 05:35 to about 06:00 local time (about 25 minutes; no CI wait because nothing was pushed), including about 4.5 minutes of full-suite run and 3 minutes of plan measurements.

**Recommended next step:** push `a9e18e3`, `660f385` and this report, confirm CI; then subtask 3 (password policy, blocklist, Argon2id benchmark), the last subtask of Batch A.

## Task 4 subtask 1 report: security foundation (2026-12-19)

**Status: COMPLETED (2026-12-19).** Implementation commit 491ff59 was pushed with the report commits; `origin/main` = 6fd7ac0. GitHub Actions on 6fd7ac0 all succeeded: CI run 50414094238, Dependency vulnerability scan run 50414094394, Performance run 50414094151. The tasks.md checkbox for task 1 is checked.

(Original status at report time: IMPLEMENTED, verified locally; the agent environment refused `git push`, so the push and CI happened afterwards.)

**Requirements:** FR-ID-035 (4.6), FR-ID-038 (4.9), FR-ID-060 (7.1), FR-ID-066 (7.7), FR-ID-067 (7.8), FR-ID-076 (8.7), FR-ID-077 (8.8), FR-ID-154 (14.5, the checks possible now), FR-ID-155 (14.6), FR-ID-160 (15.1).

**What exists:** Spring Security in front of every request. Modules declare endpoints through `EndpointRules` beans; undeclared `/api` and `/actuator` paths answer `404 NOT_FOUND` like unknown routes; `GET` and `HEAD` elsewhere stay public for the SPA's static files. CSRF through `csrf.spa()` with a cookie token (`XSRF-TOKEN`, `__Host-` prefixed when Secure) and the `X-XSRF-TOKEN` header. CSP, frame denial, nosniff, no-referrer; `/api` and `/actuator` answers `no-store`. No HTTP session, request cache, form login, Basic or default logout. JSON refusals: `401 SESSION_REQUIRED`, `403 CSRF_INVALID`, `403 FORBIDDEN`, `404 NOT_FOUND`. Tomcat's remote IP valve trusts only `buildloft.identity.network.trusted-proxies` (exact IPv4 or IPv6 literals). Startup guard: production needs Secure cookies and a trusted proxy; every environment refuses the unspecified address, non-literal values, another forwarded-header strategy and `server.tomcat.remoteip.*`; startup fails if a filter chain lacks CSRF. Spring Boot's generated in-memory user is excluded; the `/actuator` links page is off.

**Dependencies:** `spring-boot-starter-security` and `spring-security-test` (test), both from Boot 4.2.1 dependency management. `mvnw dependency:tree` before and after: new artifacts are only `spring-boot-starter-security` 4.2.1, `spring-boot-security` 4.2.1, `spring-security-config`, `-core`, `-crypto`, `-web` and `-test` 7.2.1. Other lines only moved in the tree (`spring-aop`, `spring-beans`, `spring-context`, `spring-expression`, `spring-core` 7.1.1, `commons-logging` 1.4.0); no version changed. No migration.

**Tests:** full suite `mvnw clean package`: 236 tests, 0 failures, 0 skipped, 4 min 46 s (was 201 tests, 3 min 22 s). New: `SecurityFoundationTest` (13, real embedded server: public endpoints and static files, undeclared endpoint refused and never reached, 401 contract without redirect, CSRF reject four ways and accept, CSRF cookie attributes, headers on API, static and refused answers, caching, no cross-origin grant, no session created by anonymous requests (Tomcat session manager empty), trusted IPv4 proxy, IPv6 client, trusted IPv6 proxy over `[::1]`, prepended addresses ignored), `UntrustedProxyTest` (4, real server: spoofed header ignored over IPv4 and IPv6; the real application refuses to start with six misconfigurations and in production without a proxy), `IdentityStartupGuardTest` (7), `TrustedProxyCustomizerTest` (3), `CsrfConfigurationTest` (3), `EndpointRulesTest` (2, walks every handler mapping; a second test proves the check reports undeclared mappings), `NoPrivilegedCapabilityTest` (3). Existing tests changed: only `GlobalExceptionHandlerTest` (imports the security configuration, declares its probe paths, `csrf()` on two POSTs); no expectation changed. Frontend unchanged, so frontend checks were not rerun.

**Performance (local laptop, i5-1035G1 at 991 MHz, 3 runs each, `Measure-Backend.ps1 -RunK6` with the built SPA; before = jar of 8a9cc08 built the same day):**

| Measure | Before (runs) | After (runs) | Reading |
|---|---|---|---|
| Cold start to first healthy response | 10.3, 8.3, 11.8 s (median 10.3) | 11.0, 10.7, 11.3 s (median 11.0) | About +0.7 s median; ranges overlap (RISK-016 noise) |
| Spring-reported start | 8.6, 6.9, 10.2 s | 9.4, 9.2, 9.8 s | Same reading |
| First API request (cold) | 50.8, 31.6, 28.1 ms | 39.1, 52.2, 36.5 ms | No clear change |
| Warm sequential `/api/v1/features`, PowerShell, median | 23.4, 19.2, 20.2 ms | 24.3, 31.0, 24.6 ms | About +4 ms; cause not isolated (PowerShell overhead is large; see k6) |
| k6 `/api/v1/features` median / p95 | 2.7 / 10.4, 4.4 / 30.4, 2.6 / 18.6 ms | 3.2 / 6.5, 3.1 / 6.7, 3.1 / 6.3 ms | Median +0.4 ms; p95 not worse |
| k6 `/actuator/health` median / p95 | 9.7 / 36.8, 16.6 / 81.8, 9.4 / 42.7 ms | 8.7 / 17.8, 8.8 / 18.4, 8.4 / 16.9 ms | No regression |
| k6 404 path median | 3.3, 5.4, 3.3 ms | 2.8, 2.9, 2.8 ms | Now answered by the security layer before MVC |
| k6 requests, failures | 4,308 (1 failed), 4,215, 4,362 | 4,413, 4,410, 4,425, 0 failed | Thresholds passed in all six runs |
| Idle working set | 199, 230, 198 MiB | 204, 205, 196 MiB | No change |

Lighthouse mobile (5 runs, local, after the change): performance 0.97 to 1.0, accessibility, best practices and SEO 1.0, LCP 769 to 782 ms (baseline 0.77 s), no console errors, so the CSP does not break the SPA. Lighthouse was not run before the change in this session; the baseline values come from performance-baseline.md.

**Security findings:** no secret added; `.env.example` documents the two new settings with placeholders. HSTS is Spring Security's default (one year, subdomains included, HTTPS requests only); review when the domain is chosen. Tomcat does not check that a forwarded address from a trusted proxy is an IP literal; subtask 4 (network key) must treat an unparsable address safely. A client whose own address equals a configured proxy address could add entries (Tomcat skips proxy addresses walking left); not reachable when the backend is only reachable through Caddy (FR-ID-077).

**Deviations from the design, with reasons:** (1) Undeclared paths answer 404, not 401 or 403, which keeps the existing unknown-route behavior and tests and reveals nothing about mappings. (2) The `__Host-` prefix follows the Secure setting rather than the production flag (one switch; prefix requires Secure). (3) The CSRF cookie is `SameSite=Strict` (it is only read by same-origin scripts). (4) Trusted proxies are exact addresses, not ranges; with Docker Compose the Caddy container needs a fixed address. (5) `HEAD` on API paths is now refused (404) where Spring MVC used to answer it for `GET` mappings. (6) The `/actuator` links page is disabled. (7) `EndpointRule.Access.AUTHENTICATED` exists for the 401 contract test; subtask 6 splits it into restricted and unrestricted.

**Open issues:** push and CI (resolved: pushed, CI green on 6fd7ac0). Tests take 1 min 24 s longer, mostly new Spring contexts and seven real application starts.

**Elapsed:** about 41 minutes of wall-clock work (04:43 to 05:24 local time), including about 15 minutes of performance runs. No CI wait, because nothing was pushed.

**Recommended next step:** push `bb50f9e` and `491ff59`, confirm CI, then subtask 2 (account schema, security events, current account).

## Task 2c report (2026-12-18)

**Task and spec IDs:** Task 2c; DEC-013, DEC-014 (confirmed in principle), DEC-015 (provisionally approved). **Outcome: COMPLETED against the founder's conditions.** This is a skeleton application. It is not production-ready and nothing here says otherwise.

**Founder conditions for completion**

| Condition | Result |
|---|---|
| Both commits pushed (79421a6, 377ce00), history kept separate | Done. Task 2c is 8 commits in total: 79421a6 perf, 377ce00 docs, 4188091 frontend, 783b380 perf, 1ebb1c3 ops, 8d0b09d docs, 0d3702e perf (one attempt per push), 08fb6cd docs. A ninth commit after them, 5050d28, is the Task 3 spec. (An earlier report said "six commits"; that was wrong.) |
| Linux performance workflow passes | PASSED: commit 377ce00 once and commit 8d0b09d three times. CI and dependency scan also green. |
| Performance gates verified | Pass path verified on GitHub (3 workflow runs, 5 job executions, no flapping). Fail path verified locally (impossible budgets made Lighthouse CI and the bundle check exit 1, and an unused dependency made the dependency check exit 1). Fail path on GitHub itself: NOT EXERCISED. |
| Remaining risks documented | RISK-015 to RISK-019 added; see below. |
| Deferred hosting validation recorded with a checkpoint | `docs/engineering/hosting-validation-plan.md`; checkpoint at the Task 9 completion report; roadmap and DEC-015 updated. |

**Changed files (summary):** `frontend/src/router.tsx`, `routes.ts`, `main.tsx`, `router.test.tsx`; `frontend/scripts/check-bundle-size.mjs`, `check-dependencies.mjs`; `frontend/bundle-budget.json`, `bundle-baseline.json`, `deps-baseline.json`, `package.json`; `.github/workflows/ci.yml`, `performance.yml`; `perf/lighthouse/lighthouserc.mobile.json`, `perf/scripts/Measure-Backend.ps1`; `scripts/Backup-Database.ps1`, `Restore-Database.ps1`, `Test-BackupRestore.ps1`; `.gitignore`; `docs/engineering/performance-baseline.md`, `hosting-validation-plan.md`, `hosting-evaluation.md`, `performance.md`; `docs/decision-log.md`, `risk-register.md`, `roadmap.md`, `README.md`.

**Founder additions, one by one**

| Requirement | Done | Evidence |
|---|---|---|
| Compressed JS and CSS budgets | Yes | `bundle-budget.json`; entry JS 87.2 KiB of 100, all JS 90.9 of 115, CSS 2.8 of 8 |
| Route-specific bundle sizes tracked | Yes | Per-chunk budget (12 KiB) and per-chunk baseline comparison in `check:bundle` |
| Monitor unnecessary dependencies | Yes | `check:deps` (unused package fails; production package count growth warns); OSV and `npm audit` already cover vulnerabilities |
| Route-level lazy loading | Yes | One chunk per page; the first chunk is preloaded and rendered without a fallback (a naive `React.lazy` made LCP 2.6 times worse; fixed and explained in the code) |
| Image optimization requirements before media features | NOT DONE. Deferred to the media task (Task 8); noted in DEC-014 as a precondition. | |
| Track regressions against the baseline | Yes (bundle: 10% growth warns; Lighthouse and k6 have absolute gates; no automated diff against the previous run's Lighthouse numbers) | |
| Noisy metrics advisory | Yes | TBT and slow-network LCP warn only; TBT spikes of 198 and 249 ms seen on a CI runner |
| Interaction tests when interactive features exist | Deferred by design: no interactive features yet | |
| Actual INP from field data | Not possible yet: no users | |
| Investigate slow-network LCP | Done | Latency-bound (about five round trips); bandwidth and CPU changes had no effect; remedies tested. See baseline doc. |
| Investigate the 17.6 s startup outlier | Done within the timebox; cause UNRESOLVED | 20 repeat runs reproduce it (up to 30 s); every phase slows 3 to 4 times; GitHub runner starts in 2.8 to 3.7 s; likely laptop CPU clock or contention; not confirmed. CPU clock now recorded per run. |
| No unnecessary caching or architecture | Held | No cache layer added. Static asset cache headers remain a finding for the SPA-serving task. |

**Hosting validation plan (DEC-015 deferral):** covers all 13 areas requested, with method, local-or-host, pass criteria, preconditions, a trial protocol with a cost ceiling and teardown, and a decision rule. Local rehearsals already done: backup and restore (below), startup distribution.

**Local backup restoration rehearsal (done now):** `scripts/Test-BackupRestore.ps1` seeded 5,000 synthetic rows, dumped with `pg_dump -Fc` (30 KiB), restored into a separate database in 2.5 s, matched Flyway history and every table's row count, rejected a one-byte-corrupted dump by checksum, and rejected a truncated dump through `pg_restore`. Limits: a 30 KiB database; same machine; no encryption; no off-server copy; no time-to-restore at realistic size.

**Tests run (all with evidence above):**
- Frontend: lint clean, 8 tests passed (2 new routing tests), build passed, `check:bundle` and `check:deps` passed.
- Backend: 20 tests passed on JDK 21 earlier in the session; backend code did not change in this pass, so they were not re-run.
- Lighthouse locally, final build, 5 runs per profile, assertions on: all error gates passed; one warning (TBT 296 ms).
- GitHub Actions on a Linux runner: 3 workflow runs (377ce00; 8d0b09d with three attempts; 08fb6cd), 5 job executions, Lighthouse, k6 and gates passed each time.
- Backup and restore rehearsal: PASS.
- **Not run:** the failure path of the performance workflow on GitHub; a real phone; any hosting provider; restore at realistic size; field INP.

**Security and performance findings:** no secrets in new files or scripts (the local database password is read from the ignored `.env`; `backups/` and `*.dump` are ignored); restore refuses to target the live database. CI uses a throwaway database password derived from the run id. Performance findings: slow-network LCP has 20% headroom and is latency-bound; static asset cache headers and SPA fallback routing still open; startup time on the host unknown.

**Open issues and decisions needed**
1. Startup outlier cause unresolved (RISK-016); the hosting validation plan row 1 is where it gets settled.
2. Image optimization requirements must be written before Task 8.
3. The slow-network LCP depends on server-rendered content (Task 7); revisit before Task 9.
4. Whether to keep widening the performance matrix: now one attempt per push.
5. Founder decisions still open from earlier: brand and codeache.in, rating eligibility, contact fee, moderation owner.

**Status:** COMPLETED. Not production-ready.
## Task 2b report (2026-12-18)

**Spec IDs:** DEC-013, DEC-011 (dependency scanning), tech baseline (Flyway, Testcontainers, PostgreSQL).

**Built:**
- Backend: `spring-boot-starter-jdbc`, `spring-boot-starter-flyway`, `flyway-database-postgresql`, PostgreSQL driver. JPA is not added yet (no entities until Task 4). Migration `V1__baseline.sql` enables `pg_trgm`.
- Tests: `PostgresTestConfig` starts `postgres:18` through Testcontainers with `@ServiceConnection`; full-context tests import it. `DatabaseMigrationTest` checks that migrations succeed on an empty database, that `pg_trgm` works, that the session zone is UTC, and the PostgreSQL major version.
- Local database: `docker-compose.yml` (postgres:18, loopback port 5433, 768 MB memory cap, healthcheck, password required from git-ignored `.env`). `application-local.yml` reads `../.env`.
- CI (`.github/workflows/ci.yml`): backend `mvnw verify` on Java 21; frontend `npm ci`, lint, test, build, `npm audit --omit=dev --audit-level=high`. Action versions checked on the GitHub releases API: checkout v7, setup-java v6, setup-node v7.
- Dependency scanning (final form): a job generates a CycloneDX SBOM of the backend (69 resolved components), then the OSV-Scanner v2.8.0 reusable workflow scans the SBOM and `frontend/package-lock.json` on every pull request, push to `main` and weekly. Results upload to the GitHub Security tab (code scanning), except for Dependabot and fork pull requests, which have a read-only token. Dependabot weekly for Maven, npm, GitHub Actions and docker-compose.
- Test added during verification: `MigrationImmutabilityTest` proves Flyway rejects an edited applied migration (checksum validation) and that `clean` is disabled.

**Correction (2026-12-18):** my first statement that the scan found "no known vulnerabilities in `pom.xml`" was wrong. A local OSV run showed `pom.xml` lists 13 packages without versions (managed by the Spring Boot parent), and OSV-Scanner skips all of them ("Filtered 13 local/unscannable packages"). The Maven dependencies were not being scanned at all. The SBOM step fixes this: locally, the SBOM (69 packages) and the lockfile (197 packages) scan with 0 known vulnerabilities.

### Task 2b acceptance criteria (verified 2026-12-18)

| # | Criterion | Mandatory | Evidence | Result |
|---|---|---|---|---|
| 1 | Flyway migrations apply on an empty database | Yes | `DatabaseMigrationTest` (4 tests), local and in CI | PASSED |
| 2 | Tests use a real PostgreSQL through Testcontainers | Yes | 20 backend tests locally; CI backend job on Linux | PASSED |
| 3 | Applied migrations cannot be edited silently | Yes | `MigrationImmutabilityTest`: checksum change fails `migrate()`; `clean` disabled | PASSED (local; added after the last CI run, runs in the next one) |
| 4 | CI runs backend tests and frontend lint, test, build on push and PR | Yes | CI success on `main` (runs for `799640a`, `5e6e0f3`, `358f93f`) and on Dependabot PR #1 | PASSED |
| 5 | Dependency scanning in CI covers backend and frontend | Yes | SBOM job and OSV-Scanner job success on `358f93f`; `npm audit --omit=dev --audit-level=high` in CI | PASSED (after fixing the `pom.xml` gap above) |
| 6 | Results upload to the Security tab with least privilege | Yes (founder decision 3) | "Upload to code-scanning" step success; job permissions `contents: read`, `actions: read`, `security-events: write` only; SARIF from a local run contained no secrets (the local database password was searched for and not found) | PASSED (alerts could not be read: the API needs authentication) |
| 7 | No secrets in the repository or CI | Yes | `.env` ignored; regex and password search of all committed files found nothing | PASSED |
| 8 | Local database works through Docker Compose | Yes | compose `--wait` healthy, app applied V1 | PASSED |
| 9 | Upgrade from a prior schema state | Yes when a second migration exists | Only `V1` exists | NOT APPLICABLE until `V2` |
| 10 | The scan job on a pull request | No | The PR job was replaced by the single scan job; it has not yet run on a normal pull request. Dependabot PRs may lack the token for the upload. | NOT EXECUTED |
| 11 | Actions pinned to commit SHAs | No (hardening) | Pinned to major versions | NOT DONE |
| 12 | Reading code scanning alerts from this machine | No | Needs an authenticated token | NOT EXECUTED |

One CI failure was not explained: the first run of the new SBOM job on `5e6e0f3` failed at "Generate CycloneDX SBOM". The same command succeeded on a Linux container locally and on the next run (`358f93f`) after I changed how errors are reported. Logs are not downloadable without authentication, so the cause is unknown. The step now prints errors as annotations so any recurrence is visible.

**PR #1 (Maven wrapper 3.10.2 to 3.10.3), merged 2026-12-18 as `fbe3906`:** diff content is only the version line plus a file-mode change on `mvnw` (adds the execute bit) and line-ending noise on `mvnw.cmd` (empty diff with `--ignore-cr-at-eol`, normalized in a separate commit). The Maven 3.10.3 zip's SHA-512 matches the value published on Maven Central. Release notes: bug-fix release, "Known issues: None". The Maven site lists 3.10.3 as supported and 3.10.2 as end of life. Full `mvnw clean verify` with Maven 3.10.3: 18 tests passed, no POM validation failures. PR checks: CI success, SonarCloud success. The PR's own dependency-scan run had `startup_failure` from the earlier workflow bug (fixed on `main` before the merge), so that check never ran against it; the same scan then passed on `main` after the merge. No security concerns found.

**Defect found and fixed:** the first database test failed with `invalid value for parameter "TimeZone": "Asia/Calcutta"`. The PostgreSQL driver sends the JVM zone and PostgreSQL 18 rejects this legacy alias. The app now sets the JVM default zone to UTC in a static initializer (matches the UTC-internally rule). A test asserts it. Without this, the app would fail to start on any machine set to India time.

**Also found:** another container (`afora-postgres`) already uses port 5432, so BuildLoft's database uses 5433. I did not touch the other container. Files written by Windows PowerShell's `Set-Content -Encoding utf8` had a byte-order mark that broke Java compilation. I stripped it from 22 files.

**Tests run:**
- Backend `mvnw clean test` on JDK 21 (Maven 3.10.3): 20 passed, 0 failed (error contract 6, property validation 5, feature flags and health 2, migrations and database 4, migration immutability 2, context load 1). Real PostgreSQL 18 through Testcontainers.
- Manual: `docker compose up -d --wait db` reached healthy. The packaged jar started with the local profile, applied V1 (`flyway_schema_history`: version 1, baseline, success), and `/actuator/health` returned UP.
- Frontend again after the BOM strip: lint exit 0, 6 tests passed, build passed, `npm audit` reported no known findings at the time of execution.
- YAML syntax of the workflows, Dependabot file, compose file and Spring config parsed without errors.
- GitHub Actions on `main` (read through the public API): CI success; SBOM job success; OSV-Scanner job success including "Upload to code-scanning".
- Local OSV-Scanner v2.8.0 in Docker on the SBOM (69 packages) and `package-lock.json` (197 packages): no known findings reported by the completed scan at the time of execution.
- **Not run:** see rows 9 to 12 of the criteria table. No `EXPLAIN ANALYZE` (no application queries yet).

**Performance and resources (this machine, one run each):** Database container idle with the migration applied: 36 MiB of 768 MiB, 0.07% CPU. First Spring context start with a Testcontainers database, image already cached: about 14 s. The first run that pulled the image took longer and was not timed. No endpoint timings were re-measured.

**Security findings:** the database port is bound to loopback only. The password comes from a git-ignored `.env` and compose refuses to start without it. No secret is in a tracked file (`.env` shows as ignored). CI workflow permissions are `contents: read`. Actions are pinned to major versions, not commit SHAs; pinning to SHAs is a later hardening step.

**GitHub (2026-12-18):** the founder created `piyush-ghoshi/BuildLoft` and committed `README.md` as `d179df5`. With approval, commit `799640a` (66 files) was pushed to `main`, then the repository was made public so Actions results are readable through the API (this machine has no `gh` CLI or token). Later pushes to `main`: `46c779d` (scan permissions), PR #1 merge `fbe3906`, `1623708` (SBOM scan and Security tab upload), `5e6e0f3`, `358f93f`. Local commit `f1d5832` (migration immutability test) is not pushed yet.

**GitHub Actions history:** the first dependency scan failed with `startup_failure` because the OSV-Scanner reusable workflow requests `security-events: write` and the caller granted less (confirmed in the v2.8.0 source); fixed in `46c779d`. The scan then passed but did not scan Maven (see Correction); fixed with the SBOM job. See the criteria table for the final results.

**Open issues and decisions needed:**
1. Push `f1d5832` (test only) so CI runs `MigrationImmutabilityTest`.
2. The scan job has not run on a normal pull request. Dependabot PRs may fail to upload results; the upload is skipped for them by condition, but this is untested.
3. The `afora-postgres` container uses port 5432 on this machine. It is outside this project.
4. RISK-013: Docker Desktop total memory use is not measured yet; only the BuildLoft container is (36 MiB idle). Task 2c measures it.

**Status:** COMPLETED. All mandatory criteria passed; items 9 to 12 are not applicable or non-mandatory and are listed above. **Next:** Task 2c.
## Task 2a report (2026-12-18)

**Spec IDs:** DEC-011, DEC-013 (no feature spec; lightweight process per DEC-003).

**Environment changes (approved):** `git init` run (no commits). Temurin JDK 21.0.13.1 installed with winget. Docker Desktop started; daemon reports server 29.8.1. `JAVA_HOME` was NOT changed system-wide; it still points at JDK 25. Set it per shell for Maven (see README).

**Versions verified:** Spring Boot 4.2.1 (latest release in Maven Central metadata; start.spring.io's default was 4.2.0). Java 21. Frontend from the official create-vite 9.4.1 template: Vite 8.4.4, React 19.3.1, TypeScript 7.0.x, Tailwind 4.3.5, TanStack Query 5.108.8, react-router 8.5.5, Vitest 5.1.2, oxlint. Latest `npm view` versions checked on the day. `npm ci` reproduces the install.

**Built:**
- Backend: standard `ApiError` contract and `GlobalExceptionHandler` (validation, malformed JSON, 404, 405, 5xx without leaks); validated `BuildloftProperties` (startup fails if environment or public base URL is missing or invalid; no defaults outside the `local` profile); config-backed feature flags (`ai-analyzer` off, `email-notifications` on) with `GET /api/v1/features`; Actuator exposes `health` only, no details.
- Frontend: Tailwind design tokens in `src/index.css`, `Button` and `StatusMessage` components, API client mapping the error contract, route-based lazy loading, TanStack Query setup, home page with loading, error (retry) and success states.
- Root: `.gitignore`, `.env.example` (placeholders only), README run commands.

**Changed or created files:** `backend/**` (generated by start.spring.io, then `common/error/*`, `config/*`, `application.yml`, `application-local.yml`, tests), `frontend/**` (from the create-vite template, then `src/**`, `vite.config.ts`, `package.json`), `.gitignore`, `.env.example`, `README.md`, `docs/*` (this report, DEC-011 and DEC-013 CONFIRMED).

**Tests run:**
- Backend `mvnw clean test` on JDK 21: 14 passed, 0 failed (error contract 6, property validation 5, feature flags and health 2, context load 1).
- Frontend: `npm run lint` clean, `npm test` 6 passed, `npm run build` passed, `npm audit --omit=dev` reported no known findings at the time of execution.
- Manual: the packaged jar was run. A 404, 405 and unsupported route return the standard error body. With the `staging` profile and no environment variables, startup fails naming both missing properties. With `BUILDLOFT_ENVIRONMENT`, `BUILDLOFT_PUBLICBASEURL` and `BUILDLOFT_FEATURES_AIANALYZER=true` set, the flag shows true in the API.
- Not run: Lighthouse, accessibility audit, browser test of the frontend (deferred to 2c harness; the frontend was not opened in a browser). No database, so no `EXPLAIN ANALYZE`.

**Performance evidence (local, one machine, not a benchmark):** Packaged jar, JDK 21, Windows, `localhost`, 30 sequential requests after startup. Cold: JVM start to first successful health response 6.4 s; first `/api/v1/features` request 11 ms. Warm: `/api/v1/features` median 2.4 ms, p95 4.5 ms; `/actuator/health` median 6.2 ms, p95 8.0 ms. Frontend production build: main chunk 107 kB gzip, home page chunk 3.6 kB gzip, CSS 2.8 kB gzip.

**Security findings:** Errors never include stack traces or exception text (tested). Actuator exposes only `health` without details (tested; `/actuator/env` returns 404). No secrets in files; `.env` is git-ignored. No authentication exists yet, by design (Task 4). Spring Security is not added yet; the feature-flag endpoint is public and read-only.

**Open issues and decisions needed:**
1. The system `JAVA_HOME` still points at JDK 25. Do you want it changed to JDK 21 permanently, or keep setting it per shell?
2. The PATH Java is still 17. Same question.
3. Lighthouse and a browser check are not done yet.
4. The Docker daemon is running now. Memory use of Docker Desktop on this 11.8 GB machine is unmeasured (RISK-013).
5. Earlier open questions: brand (codeache.in sub-brand, name finalised or working), rating eligibility, contact fee, moderation owner.
6. Nothing is committed. Do you want a first commit?

**Status:** IMPLEMENTED (verified for backend and frontend unit tests, build and lint; browser and Lighthouse checks not run). **Recommended next task:** 2b (Flyway, PostgreSQL via Testcontainers, GitHub Actions CI, dependency scanning). I have not started it.

## Task 1 review (2026-12-18)

Verified: all listed files exist; dossier copy SHA-256 matches the original (D128EB48...B81D); no broken relative links; no secret patterns found; roadmap arithmetic recomputed and correct; steering files match the active rules; preflight matches the machine.
Added after first write: DEC-012 (BuildLoft working name), open items from `BuildLoft-Kiro-Handover.md`, a PROPOSED follow-up-improvement metric in `mvp-scope.md`, DEC-011 as a Task 2 blocker in `roadmap.md`.
Founder decisions still needed before Task 1 can be marked COMPLETED: approve Task 1; approve DEC-011 (before Task 2) and DEC-010 (before Task 14); brand (codeache.in sub-brand, "finalised" vs "working" name); rating eligibility; whether to split Task 2. Not run: `git init`, JDK 21 or PostgreSQL install, Docker start (all need approval).

## Task 1 files

Created: `README.md`, `docs/README.md`, `docs/decision-log.md`, `docs/mvp-scope.md`, `docs/roadmap.md`, `docs/risk-register.md`, `docs/progress.md`, `docs/engineering/performance.md`, `docs/engineering/security.md`, `docs/product/Projectify_Claude_Opus_Review_Dossier.md` (verbatim copy), `.kiro/steering/product.md`, `tech.md`, `security-performance.md`, `testing.md`.
Not modified: `instructions.md` and the original dossier in `opera downloads`.

## Preflight (read-only, run 2026-12-18, Windows 11 Home 10.0.26300)

| Tool | Result |
|---|---|
| Git | 2.53.0.windows.1. Workspace is not a Git repository (no `git init` run). |
| Java on PATH | OpenJDK 17.0.20.1 (Zulu 17 LTS) |
| `JAVA_HOME` | `C:\Program Files\Android\Android Studio\jbr` (Java 25.0.2, JetBrains) |
| Maven | 3.9.5 at `C:\tools\apache-maven-3.9.5`. It runs on the `JAVA_HOME` JDK (25), not the PATH one. |
| Node.js | v24.13.1 |
| npm | 11.8.0 |
| psql / PostgreSQL | Not installed or not on PATH |
| Docker | Client 29.8.1, Compose v5.5.1. Daemon not running (Docker Desktop engine pipe missing). |
| Disk | C: 63 GB free; D: 193 GB; E: 300 GB; F: 260 GB |
| RAM | 11.8 GB total, about 2.3 GB free at check time |
| CPU | 8 logical processors |
| Ports 5432, 8080, 5173 | None listening |

## Missing or mismatched prerequisites

1. JDK 21 LTS not installed (PATH has 17; `JAVA_HOME` has 25 and Maven uses it).
2. PostgreSQL not installed.
3. Docker Desktop daemon not running.
4. No Git repository yet (needs your decision to initialize).
5. Not checked: Kiro Pro+ credit balance, Groq account limits, GitHub repository, domain DNS access.

## Task 3 report (2026-12-18)

**Task and spec IDs:** Task 3, email and background jobs; spec `.kiro/specs/email-and-jobs/` (requirements 1 to 15, 50 criteria); DEC-016 (conditionally approved), DEC-017 (no domain assumed), DEC-003 (workflow). **Outcome: IMPLEMENTED, awaiting founder review.** Not production-ready. No real email was sent, nothing was bought, no domain or DNS was configured, no production deployment was made.

**Acceptance results.** Each criterion and the tests that prove it are in the traceability table of `requirements.md`. Summary by group:

| Group | Result |
|---|---|
| Jobs: transactional enqueue, dedupe, delayed runs, atomic claim, bounded pool, unhandled types | Pass (`JobQueueTest`, `JobRepositoryTest`, `JobWorkerTest`, `JobWorkerConcurrencyTest`, `JobsPropertiesTest`) |
| Jobs: retries with jitter, permanent failure, requeue, crash recovery, stale results, shutdown | Pass, with one limit: crash recovery was simulated by abandoning a lease. A real `kill -9` of the process was not run |
| Retention: 7 days, 30 days, 14 days, bounded batches | Pass (`JobCleanupTest`, `EmailRetentionTest`) |
| Email: never blocks, idempotent, classes, validation, throttling, breaker, scrubbing, no leaks, escaping, no HTTP endpoint | Pass (`EmailEnqueueTest`, `SendEmailHandlerTest`, `EmailRetentionTest`, `EmailLogLeakTest`, `NoQueueEndpointTest`, and others) |
| No accidental delivery and production guard | Pass, including the real `EmailConfiguration` refusing to start (`EmailStartupGuardTest`) |
| Mailpit local testing | Pass: compose profile started by hand (healthy, loopback only), Testcontainers end-to-end test sends over real SMTP and reads the message back |
| Observability | Pass at the unit level. Metrics are in-process only; nothing exposes them over HTTP yet |
| Performance (15.1 to 15.3) | Measured, see below. Criterion 15.1 was reworded: the original "one COUNT" contradicted criteria 10.1 to 10.3 |
| 15.5 abrupt kill | **Partly proven** (simulated). Real kill NOT RUN |
| 15.6 no extra service | Pass: the only additions are `spring-boot-starter-mail`, `angus-mail`, and the optional local Mailpit container |

**Implementation summary.** `app.buildloft.jobs`: a PostgreSQL table claimed with `FOR UPDATE SKIP LOCKED`, leases with a UUID fencing token on the database clock, attempts counted at claim so a job that crashes the worker is parked as DEAD, full-jitter backoff, a watchdog that interrupts a handler before its lease ends, graceful shutdown, a maintenance thread for retention and gauges. `app.buildloft.email`: `EmailService.enqueue` (mandatory transaction), `SendEmailHandler`, providers none, log, recording, smtp, recipient allow-list, production guard, per-type throttling, circuit breaker, link builder, template registry. Flyway `V2__jobs_and_email.sql`.

**Decisions made during the task (all within the approved scope)**

| Decision | Reason |
|---|---|
| Custom queue kept after comparing db-scheduler 17.3.0 | See DEC-016 and [engineering/jobs-and-email.md](engineering/jobs-and-email.md). Margin was moderate |
| Global throttle index made partial (accepted statuses only) | A 100,000-row flood of throttled rows made the global count take 23 ms. With the partial index: 0.4 ms |
| `V2` edited before its first push (two partial indexes, then this one) | V2 had never been applied outside local and test databases. It was pushed with 6571a4f and is now immutable; `PushedMigrationsTest` pins its hash (added in the review follow-up below) |
| Idempotency keys containing `@` are refused | Keys outlive the address by 14 days |
| Error text from the provider is sanitized before logging, even for the permanent rejection path | Found by the log-leak test design; the SMTP sender already drops server text, but a different sender might not |
| Permanent provider rejection finishes the message FAILED and the job SUCCEEDED | The job did its work; retrying cannot help |
| `X-BuildLoft-Message-Id` header instead of a deterministic `Message-ID` | A repeated `Message-ID` can make mail clients drop a legitimate second copy |
| GreenMail not built | Compatibility with Jakarta Mail 2 and Boot 4 unverified, and Mailpit covers the need |

**Changed files (summary):** `backend/pom.xml`; `backend/src/main/java/app/buildloft/jobs/**` (20 files) and `email/**` (30 files); `backend/src/main/resources/db/migration/V2__jobs_and_email.sql`, `application-mailpit.yml`; tests in `backend/src/test/java/app/buildloft/jobs/**` (12 test classes) and `email/**` (17 test classes), plus test support; `docker-compose.yml`, `.env.example`, `README.md`; `.kiro/specs/email-and-jobs/*`; `docs/engineering/jobs-and-email.md`, `domain-configuration.md`, `performance-baseline.md`; `docs/decision-log.md`, `risk-register.md`, `roadmap.md`, `progress.md`, `current-state.md`, `README.md`.

**Tests run**

- Backend, full suite on JDK 21 with PostgreSQL 18 in Testcontainers: see the result line under "Final verification" below.
- Frontend: `npm ci`, lint, 8 tests, build, `check:bundle` (90.9 KiB total JS of 115) and `check:deps` all exit 0. No frontend code changed.
- Mailpit: image `axllent/mailpit:v1.35.1` pulled, started through the compose profile, healthy, ports bound to 127.0.0.1 only; stopped and removed afterwards.
- Mutation check: removing the sanitizer from the permanent-rejection log line made `EmailLogLeakTest` fail; restored.
- GitHub Actions on commit 6571a4f (pushed 2026-12-18), all passed: CI (frontend lint, test, build, audit; backend on Java 21 with PostgreSQL via Testcontainers), Dependency vulnerability scan (Maven SBOM, OSV-Scanner: no findings reported for the two new mail libraries), Performance (Lighthouse and k6, attempt 1 passed).
- **Not run:** a real provider; a real process kill; more than one application instance; load beyond 2,000 jobs; Lighthouse and API timings run locally (no page or endpoint changed; the CI performance workflow did run and pass).

**Security findings**

| Finding | Evidence | Status |
|---|---|---|
| Provider error text could reach logs through the permanent-rejection path | Test fails when the sanitizer is removed | Fixed in this task |
| Idempotency key could carry an address | `EmailLogLeakTest.anIdempotencyKeyThatContainsAnAddressIsRefused` | Fixed for `@`. Other personal data in a key cannot be detected (RISK-029) |
| No real secrets in the new files | Pattern scan of tracked and new files: only placeholders and obviously fake test values; `.env` is ignored | Clean |
| No HTTP surface for the queue or email table | `NoQueueEndpointTest`, 15 paths, GET and POST | Pass |
| Throttled requests are stored for 14 days, so a flood grows the table | Reasoned, global count measured fast | RISK-027. Task 4 must rate limit in front of `enqueue` |
| Dependency vulnerabilities for the two new libraries | The OSV scan runs in CI on push | Scan passed in CI on 6571a4f |

**Performance and measurements** (local laptop, not the host, no capacity claims; details and plans in [engineering/jobs-and-email.md](engineering/jobs-and-email.md))

| Item | Result |
|---|---|
| Email enqueue including its own commit, 300 runs | p50 5.71 ms, p95 8.56 ms, p99 9.85 ms (earlier run in this task, not repeated after later edits) |
| Two workers, trivial jobs | 649 jobs/s against a floor of 50 (earlier run) |
| Claim, cleanup and idle-poll plans at 100,000 rows | Index scans: 0.136 ms, 1.19 ms, 0.023 ms |
| Throttle counts at 100,000 rows, steady state | 0.04 ms (recipient), 0.03 ms (requester), 0.46 ms (global), warm; cold first runs 0.065, 0.051 and 2.27 ms |
| Global count under a 100,000-row flood | 22.8 to 26.8 ms before the fix, 0.37 to 0.48 ms after |
| Cold start, 5 runs | 8.9 to 12.1 s, median 10.5 s, against a baseline median of 9.5 s (range 8.3 to 30.3 s). Within the unexplained variance of RISK-016; not proven either way |
| Idle memory | 197 to 210 MiB against 203 to 217 MiB |
| Warm API latency | 19.6 to 23.6 ms against 19.6 to 22 ms |

**Open issues and decisions needed**

1. **Task 4 must rate limit sign-up, resend and recovery by network address before calling `EmailService.enqueue`** (RISK-027), and must answer identically whether or not an account exists. Both belong in the Task 4 requirements.
2. The requester and global throttle caps are provisional guesses. The per-address value of 5 per hour is yours.
3. Deployment decision: expose metrics over HTTP, or not, and how. Not needed until a deployment exists.
4. A real `kill -9` recovery test and a two-instance test are worth running once on the hosting trial machine.
5. Criterion 15.1 was reworded (see above). This is a correction, not a change of behavior. Say if you want it reverted.
6. Task 3 left no unresolved failing test.

**Recommended next task:** Task 4, identity (sign-up, email verification, login, password reset). It is a three-gate task (DEC-003) that touches authentication, authorization and privacy, so it needs a full requirements, design and tasks approval before any code. I have not started it.

### Final verification (Task 3, local)

- `mvnw clean test` on JDK 21: **194 tests, 0 failures, 0 errors, 0 skipped**, BUILD SUCCESS, 2 min 37 s. The same suite had passed earlier in the session at 192 tests (before `LoggingEmailSenderTest` was added). Jobs: 65 tests. Email: 109 tests, including `MailpitEndToEndTest` (4) against a real SMTP server. The other 20 are Task 2 tests (application start, error contract, configuration, feature flags, migrations).
- Frontend: `npm ci`, lint, 8 tests, build, `check:bundle`, `check:deps`: all exit 0.
- Timing-sensitive tests (circuit breaker, worker concurrency, hung handler) passed on every run in this session. They were not run repeatedly to hunt for flakiness. If one flakes in CI, it is reported, not retried until green.

## Task 3 founder review: findings and resolution (2026-12-19)

**Status: IMPLEMENTED, review findings resolved, awaiting your final approval. Not COMPLETED.** Founder review of 6571a4f accepted the direction and the three-COUNT approach for 15.1, and asked for four items. Evidence and detail: [engineering/jobs-and-email.md](engineering/jobs-and-email.md), sections "Concurrency behavior", "Idempotency lookup", "Failure recovery: evidence", "Deferred validation checkpoints".

| # | Finding | Root cause | Change | Evidence |
|---|---|---|---|---|
| 1 | Criterion 15.1 allowed one idempotency lookup, the code does a second one after an insert conflict | The wording described the normal path only. The second lookup is a real, rare path: the same key arriving with a different address or requester holds different locks, so the first lookup can miss a row another open transaction is about to commit | 15.1 rewritten: three logical limits (a requirement) separated from three COUNT queries (a choice); normal and exceptional paths described separately. Design steps 3 to 8 rewritten to match the code (they had the insert before the counts). No performance requirement weakened | `EmailIdempotencyConflictTest` (2): forces the interleaving deterministically, checks through `pg_locks` that the second transaction waits inside its insert, covers first-commits and first-rolls-back |
| 2 | "Requester and global limits overshoot by one or two" was never verified | It was an estimate. Measured, it is false: with READ COMMITTED every concurrent request counts the same committed rows | **Requester limit made exact** with a second advisory lock, taken together with the address lock in ascending key order (no deadlock). **Global cap left soft on purpose**, bounded by (transactions open at once - 1) and now documented and asserted as such. A global lock would put every enqueue of a class in one queue | `EmailConcurrencyMeasurementTest` (2): 8 scenarios x 5 concurrency levels x 5 runs, real PostgreSQL, plus a 20-round deadlock test that fails when the lock order is inverted |
| 3 | Real process kill not tested | Only a simulated crash existed | New test kills a real child process mid-send and restarts | `ProcessKillRecoveryTest` |
| 4 | Stale "V2 not pushed" statements; migration immutability only simulated | V1 and V2 are on `main` | Statements corrected; `PushedMigrationsTest` pins SHA-256 of V1 and V2 so an edit fails in CI | `PushedMigrationsTest` (2) |

**Concurrency numbers** (configured limits 5 per address, 10 per requester, 20 global; worst of 5 runs; "in flight" = simultaneous enqueue transactions, 10 = default pool):

| Limit | Overshoot before | Overshoot after | Notes |
|---|---|---|---|
| Address | 0 at 10, 25, 50 | 0 | Unchanged, now verified at the boundary too |
| Requester | up to 40 (all 50 accepted against a limit of 10); 9 at 10 in flight | **0 in every row** | Latency for the source that sends the burst: p95 61 to 88 ms at 10 in flight, 577 ms for 50 in flight |
| Global | up to 30; 9 at 10 in flight | up to 27 at 50 in flight, 9 at 10 in flight | Within the bound (in flight - 1) in every row. Acceptable for the pilot: provider protection, not a security boundary |
| Idempotency, 10 to 50 identical keys | 1 message, 1 job | 1 message, 1 job | Same address and different addresses |
| Unexpected failures, deadlocks | 0, 0 | 0, 0 | PostgreSQL's deadlock counter checked around every burst |

**Process kill result:** child process killed with `destroyForcibly` while the provider stand-in held an accepted message; the job stayed RUNNING under a dead lease; a new process finished all 3 messages (SENT, 3 jobs SUCCEEDED, 0 DEAD, address and parameters removed), the interrupted job at attempt 2, and the interrupted message was accepted twice. That is the documented duplicate window, observed.

**Updated performance measurements** (laptop, 300 sequential enqueues each in its own transaction, including commit): no requester key p50 6.08 / p95 10.61 / p99 11.78 ms; with requester key (two locks, three counts) p50 6.52 / p95 9.51 / p99 12.47 ms. Earlier figure p95 8.56 ms (a single earlier run). The throttle query plans and the flood fix are unchanged. Test time added to the suite: about 52 s (concurrency), 21 s (process kill).

**Tests run:** backend `mvnw clean test` on JDK 21 with PostgreSQL 18 in Testcontainers: **201 tests, 0 failures, 0 skipped**, 3 min 22 s (194 before the review plus 7 new). Frontend was not touched. GitHub Actions on commit 7347be6 (the fix and its tests), all passed: CI (frontend; backend on Java 21 with PostgreSQL via Testcontainers, 122 s, which includes the concurrency, idempotency-conflict, process-kill and migration-pinning tests on a Linux runner), Dependency vulnerability scan (SBOM and OSV), Performance (Lighthouse and k6, attempt 1, 185 s). Documentation-only commits after 7347be6 were not run through CI again, as you allowed.

**Remaining limitations, each with a checkpoint** (full table in jobs-and-email.md): real email provider (staging send test at the real-delivery task); more than one application instance and any load figure on the host (hosting validation milestone, Tasks 8 and 9, then rerun the concurrency and kill tests on two instances); kill of the database, power loss and kill during a migration (not tested); exact global cap (pilot review); provisional requester and global caps (pilot).

**Spec validator:** requirements.md, design.md and tasks.md validated after the edits (see the final report).

**Recommendation:** Task 3 can be closed on your approval. Nothing found in this review needs a redesign. Two points for Task 4: rate limit by network address before `enqueue`, and keep `enqueue` last in its transaction (RISK-027, jobs-and-email.md).

### Task 3 closure (2026-12-19)

**Status: COMPLETED.** Founder approval received 2026-12-19 (DEC-023). The review findings were judged resolved sufficiently for this stage. No further Task 3 redesign without evidence.

**Accepted:** the global email cap is a soft limit for the pilot. Its overshoot bound (enqueue transactions open at once minus one, at most 9 with the default pool of 10) holds only while these assumptions hold, so **it must be reconsidered whenever any of these changes:** the database connection pool size, the number of application instances, or how long transactions stay open around an `enqueue` call (for example enqueue moving earlier in a long transaction). Task 4 changes the last one; its design keeps password hashing outside the transaction and calls `enqueue` last (see `.kiro/specs/identity/design.md`). The checklist is in [engineering/jobs-and-email.md](engineering/jobs-and-email.md), section "When to recompute the global overshoot bound", and in RISK-030.

**Limitations retained, each with its validation checkpoint** (same table as jobs-and-email.md, "Deferred validation checkpoints"):

| Limitation | Checkpoint |
|---|---|
| Real email provider integration | The task that introduces real delivery: staging send test with a seed list (RISK-028) |
| Multi-instance operation | Hosting validation milestone, Tasks 8 and 9 (DEC-022); rerun the concurrency and kill tests on two instances |
| Larger realistic workloads | Hosting validation milestone; any figure on the production host |
| Database failure recovery | Hosting validation milestone: kill the database during sends and migrations on the trial host |
| Power-loss recovery | Hosting validation milestone (needs a real host; it cannot be simulated honestly on a laptop) |
| Migration interruption recovery | Before the first production deployment: interrupt a migration against a restored copy |
| Global throttle accuracy | Pilot review, or when pool size, instance count or transaction behavior changes (DEC-023) |
| Production hosting validation | DEC-015 and the hosting validation plan; needs a separate financial approval |
