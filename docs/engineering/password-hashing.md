# Password hashing: parameters, permit pool and benchmark

Identity Task 4, subtask 3 (FR-ID-024 to FR-ID-027, D-02, RISK-032). Measured 2026-12-19 on the development laptop. **These numbers describe this laptop only. They are not a capacity statement for any server** (RISK-016, RISK-032).

## What is configured

| Setting (`buildloft.identity.hash.*`) | Value | Source |
|---|---|---|
| `memory-kib`, `iterations`, `parallelism` | 19456, 2, 1 | D-02 (approved floor); every environment refuses less (DEC-027) |
| `salt-length`, `hash-length` | 16, 32 bytes | Design; every environment refuses less (DEC-027) |
| `permits` (N) | **2** | This benchmark |
| `max-waiting` (M) | **4** | Design rule M about 2N |
| `max-wait` (W) | **2 s** | This benchmark (limit runs) |
| `retry-after` | 5 s | Sent with every 503 `TEMPORARILY_BUSY` |

Implementation: `app.buildloft.identity.password` (`PasswordHasher` with Spring Security's `Argon2PasswordEncoder` and Bouncy Castle `bcprov-jdk18on` 1.87; `HashPermits`, a fair semaphore with a bounded waiting count). The password is NFKC-normalized before hashing and verifying. Hashing refuses to run on a thread with an active transaction or a bound connection, so no connection is ever held while hashing or waiting. A refused request gets 503 `TEMPORARILY_BUSY` with `Retry-After`; it must not be counted as a failed login (subtask 7). `needsRehash` reports hashes made with weaker parameters (lower memory or iterations, shorter salt or hash, another Argon2 variant or version) so login can rehash outside the transaction.

Accepted asymmetry (design): the Bouncy Castle implementation does not use the optimizations an attacker's cracking hardware uses.

### Enforcement of the minimum (DEC-027)

- **Every running application enforces the floor.** `IdentityProductionGuard` refuses to start in PRODUCTION, STAGING and LOCAL (the local profile, the default profile and `spring-boot:run`) when any of `buildloft.identity.hash.memory-kib`, `iterations`, `parallelism`, `salt-length` or `hash-length` is below the table above, naming the property and the minimum. `PasswordConfiguration` checks again before it builds the hasher, so a context without the guard still cannot get a weaker hasher. Stronger values are allowed.
- **The benchmark uses the approved parameters.** It runs in the application context (so the guard applies) and also asserts the floor itself; it never uses the test helper below.
- **Reduced parameters exist only in test sources.** `IsolatedWeakHashing` (`backend/src/test/java/.../identity/password/`) is the only way to hash with them (64 KiB, 1 pass). It is not in the application jar, and no property, profile or command-line value turns it on. A test opts in explicitly, with `@Import(IsolatedWeakHashing.Override.class)` or `IsolatedWeakHashing.hasher(...)`, and both refuse any environment other than LOCAL. Use it only where a test needs many hashes and does not test hashing, and give the reason next to the use. No test uses it today: every existing test hashes with 19456/2/1 (the weaker encoders in `PasswordHasherTest` only build stored hashes for rehash detection; they do not configure the hasher). `IsolatedWeakHashingTest` fails if application code mentions the helper or builds a `PasswordHasher` anywhere except `PasswordConfiguration`.
- **End-to-end proof with the real configuration:** `PasswordHashingIntegrationTest.theRealApprovedConfigurationHashesVerifiesAndDetectsWeakerHashes` (full Spring context, PostgreSQL, real Argon2id at 19456/2/1: hash, verify, rehash detection for the library default and a one-pass hash).

## Method

- Harness: `backend/src/test/java/app/buildloft/identity/password/PasswordHashBenchmark.java`, a full application on a random port with PostgreSQL 18 in Testcontainers and the job worker off. Not part of the normal suite (the class name does not end in `Test`); run it by name, one JVM per concurrency level so the first round is really cold. Commands are in the class comment.
- Levels mode: c threads hash at once through a pool of c permits (no waiting), in rounds started by a barrier. **Cold** = the first round in a fresh JVM (Argon2 and Bouncy Castle classes not loaded, not compiled). Then a warm-up (max(4, 16/c) rounds). **Warm** = max(12, 64/c) rounds (64 to 96 hashes).
- Measured per hash: duration (nanoTime around `hash()`), bytes allocated by the hashing thread (`ThreadMXBean.getThreadAllocatedBytes`). Sampled every 10 ms: heap used and committed, process private bytes (`getCommittedVirtualMemorySize` on Windows), active pool connections (Hikari), system CPU. Process CPU = process CPU time over wall time, in cores; it includes GC threads, Tomcat and the measuring threads.
- Unrelated request: sequential `GET /api/v1/features` every 20 ms over real HTTP, 5 s before any hashing (baseline) and during the warm phase.
- Limit mode: the configured pool (N, M, W) receives bursts of N+M, 2(N+M) and 4(N+M) simultaneous calls.
- Machine: Intel i5-1035G1, 4 cores, 8 threads, 11.8 GiB RAM, Windows, "High performance" power plan, Docker Desktop running, JDK 21.0.13 (Temurin), default G1 heap limit 3014 MiB unless stated. WMI reports 991 MHz throughout. The `% Processor Performance` counter, sampled every second over each whole run (including JVM and container start), had medians of 225 to 248 % of the 991 MHz base, so the effective clock was about 2.2 to 2.5 GHz with turbo. The counter was not isolated to the measured phase.
- Two full sets (A and B, 06:37 to 06:44 local time) with the default heap, and set C with `-Xmx512m`.

## Results

### Warm hashing, default heap (two sets)

| c | Hash p50 (ms) A / B | Hash p95 A / B | Max A / B | Throughput (hashes/s) A / B | Process CPU (cores of 8) A / B | System CPU avg A / B |
|---|---|---|---|---|---|---|
| 1 | 52 / 47 | 73 / 64 | 99 / 69 | 18.2 / 20.3 | 1.69 / 1.65 | 54 / 44 % |
| 2 | 60 / 62 | 88 / 106 | 96 / 111 | 30.3 / 28.5 | 2.94 / 2.95 | 56 / 53 % |
| 4 | 103 / 120 | 152 / 196 | 166 / 228 | 35.2 / 30.2 | 4.89 / 4.51 | 71 / 82 % |
| 8 | 212 / 199 | 291 / 281 | 302 / 321 | 32.1 / 33.7 | 5.04 / 5.77 | 90 / 88 % |

### Cold first round (fresh JVM)

| c | Set A, per-hash ms | Set B, per-hash ms |
|---|---|---|
| 1 | 327 | 350 |
| 2 | 408, 408 | 501, 501 |
| 4 | 628 to 675 | 499 to 507 |
| 8 | 587 to 612 | 718 to 796 |

The first hash after start is 6 to 8 times slower than a warm one (class loading and interpreted code). The first login after a deployment pays it once.

### Memory and connections, default heap

| c | Allocated per hash | Heap used before, peak (MiB) A / B | Heap committed peak A / B | Process private bytes before to peak (MiB) A / B | GC collections, time A / B | Max active connections |
|---|---|---|---|---|---|---|
| 1 | 19.8 MiB | 41, 177 / 41, 187 | 284 / 262 | 398 to 538 / 404 to 522 | 24, 74 ms / 21, 60 ms | 0 / 0 |
| 2 | 19.8 MiB | 41, 246 / 41, 243 | 364 / 374 | 425 to 634 / 434 to 659 | 23, 80 ms / 24, 110 ms | 0 / 0 |
| 4 | 19.8 MiB | 41, 429 / 41, 347 | 1068 / 1380 | 428 to 1363 / 414 to 1673 | 22, 185 ms / 23, 205 ms | 0 / 0 |
| 8 | 19.8 MiB | 41, 690 / 41, 577 | 1392 / 1472 | 422 to 1688 / 421 to 1756 | 29, 420 ms / 30, 381 ms | 0 / 0 |

Each running hash needs about 19.8 MiB (19 MiB of Argon2 memory plus overhead), measured exactly from the thread allocation counter. Peak heap and process memory are larger because G1 lets short-lived 19 MiB arrays accumulate when the heap limit is large: with a 3 GiB limit the process grew by about 140 MiB at c=1 and about 1.3 GiB at c=8.

### Memory with a 512 MiB heap (set C)

| c | Hash p50 / p95 / max (ms) | Throughput | Heap peak, committed peak (MiB) | Private bytes before to peak (MiB) | GC collections, time | Unrelated p50 / p95 / max (ms) |
|---|---|---|---|---|---|---|
| 2 | 72 / 104 / 115 | 25.9/s | 234, 341 | 416 to 615 | 35, 180 ms | 6.1 / 20.6 / 23.4 |
| 4 | 133 / 205 / 237 | 26.0/s | 398, 469 | 414 to 745 | 44, 346 ms | 11.5 / 52.2 / 100.4 |
| 8 | 256 / 318 / 330 | 26.2/s | 400, 503 | 421 to 778 | 72, 604 ms | 22.0 / 139.8 / 154.9 |

A heap limit bounds the process memory at the cost of more GC. The deployment must set the heap explicitly (hosting validation).

### Unrelated requests (`GET /api/v1/features`), default heap

| c | Baseline p50 / p95 (ms) A / B | During hashing p50 / p95 / max (ms) A | B |
|---|---|---|---|
| 1 | 3.5 / 5.5, 3.9 / 7.2 | 4.8 / 10.9 / 16.9 | 4.4 / 8.5 / 13.0 |
| 2 | 3.8 / 6.9, 3.7 / 5.4 | 5.4 / 17.0 / 22.6 | 6.1 / 18.6 / 26.6 |
| 4 | 4.8 / 8.8, 3.8 / 5.9 | 9.7 / 22.7 / 42.7 | 9.0 / 40.0 / 72.4 |
| 8 | 3.7 / 6.8, 3.9 / 6.3 | 12.0 / 84.8 / 111.2 | 10.8 / 87.3 / 124.7 |

All stay inside the 300 ms API budget on this laptop. The effect grows with c: at c=8 the p95 of an unrelated request is 12 to 14 times its baseline.

### Behavior at the limit (N=2, M=4)

| Burst (simultaneous calls) | W = 2 s | W = 100 ms |
|---|---|---|
| 6 (N+M) | 6 succeed, latency p50 212 to 228 ms, max 315 to 331 ms; 0 refused | 2 succeed; 4 refused at the wait bound after 112 to 113 ms |
| 12 | 6 succeed (max 222 to 279 ms); 6 refused at once, within 4.6 ms | 4 succeed; 6 refused at once (0.1 ms); 2 refused after 104 ms |
| 24 | 6 succeed (max 185 to 324 ms); 18 refused at once, within 0.1 ms | 4 succeed; 18 refused at once; 2 refused after 104 ms |

Unrelated requests during the W = 2 s bursts (warmed endpoint): p95 14 to 25 ms. Refusals are immediate and hold no connection; correctness of the bounds is also proven by `HashPermitsTest` in CI (deterministic cases and a seeded random-burst property test).

## Choice of N, M and W, and why

Design rule: the largest N whose p95 stays acceptable and whose memory fits with margin, never above the core count; M about 2N; W a few seconds. "Acceptable" was set before choosing: hash p95 at most 150 ms on this laptop, so a login (one hash plus a few milliseconds of SQL) keeps a wide margin under the 300 ms API target on a host that may be slower.

- **N = 2.** p95 88 to 106 ms (set C 104 ms). N = 4 fails the criterion in both sets (152 and 196 ms) and adds only 0 to 16 % throughput (30 to 35 against 28 to 30 hashes per second; set C shows no gain at all), because the 4 physical cores are saturated and hyper-threads add little to Argon2. N = 2 also halves the effect on unrelated requests compared with N = 4. Memory for two running hashes is about 40 MiB. The target VPS core count is not known (DEC-015); entry plans commonly have 2 vCPUs, so N = 2 also respects "never above the core count" there. Re-measure on the hosting trial.
- **M = 4** (2N). Waiting holds a request thread but no connection and no hash memory.
- **W = 2 s.** With N = 2 and M = 4 the longest observed wait plus hash was 331 ms, so W only acts when the host stalls for seconds (CPU steal, long GC). It bounds how long a thread can be held.
- **Retry-After 5 s.**

What this means for users on this laptop: about 28 to 30 hash operations per second per application instance; a burst of more than 6 simultaneous hash requests gets 503 with Retry-After for the excess. Sign-up, verification, login, reset and password change each need one or two hashes.

## Open points

- **Burst tolerance.** A classroom pressing "sign up" in the same second could exceed 6 simultaneous hash requests. The shared-network scenarios of subtask 12 (FR-ID-075, FR-ID-173) measure this; if they show legitimate refusals, raising M (not N) is the cheap lever, because waiters cost a thread each and nothing else. Per FR-ID-079 the value then changes with the evidence recorded here.
- **Host.** Repeat the benchmark on the hosting trial with the production heap limit (RISK-032, hosting validation).
- **Authentication latency budget** (FR-ID-151): not proposed yet; endpoint latencies come with subtask 7.
