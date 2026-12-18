# Performance baseline (Task 2c)

Measured on 2026-12-18. Every number below comes from a run on the machine described here, using the scripts in `perf/`. Raw reports are written to `perf-results/` (git-ignored); the CI job uploads its own copy as an artifact.

**What this is:** a reproducible starting point for a skeleton application, so later tasks can be compared against it.
**What this is not:** a statement about production readiness, real-user performance, or capacity. The skeleton has one page, no authentication, and one trivial database-free endpoint. Targets in the table below are product goals from [performance.md](performance.md); "meets" means "meets on this lab setup", not "meets for users".

## Measurement environment

| Item | Value |
|---|---|
| Machine | Windows 11 laptop, 8 logical CPUs, 11.8 GB RAM, other applications running |
| Backend | Spring Boot 4.2.1, JDK 21.0.13 (Temurin), Maven 3.10.3, jar built with `mvnw package` |
| Database | PostgreSQL 18.7 in Docker (`buildloft-db-1`, 768 MB limit), one migration applied |
| Frontend | Production build served by the backend (`static-locations` pointing at `frontend/dist`), gzip enabled |
| Browser | Chrome 159.0.8154.60, Lighthouse 13.9.0 through Lighthouse CI 0.18.0 |
| Load tool | k6 2.4.0 in Docker; traffic crosses Docker Desktop's network bridge, which adds a little latency |
| Network | Localhost for the backend. No real network between client and server. |

Limits of the setup: laptop CPU frequency scaling, Windows Defender, and other processes add noise. The Lighthouse "mobile" results use Lighthouse's simulated throttling on a desktop browser, not a real phone.

## How to reproduce

```powershell
docker compose up -d --wait db
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
cd frontend; npm ci; npm run build; cd ..
cd backend; .\mvnw.cmd -DskipTests package; cd ..
# Cold start, memory, CPU, k6 (writes perf-results\<label>-backend.json)
.\perf\scripts\Measure-Backend.ps1 -Label default -StaticDir frontend\dist -RunK6
.\perf\scripts\Measure-Backend.ps1 -Label small -JvmArgs '-Xmx256m','-XX:+UseSerialGC','-Xss512k' -StaticDir frontend\dist -RunK6
# Lighthouse (start the backend first, see the script header); then summarize
cd perf; npm ci
$env:CHROME_PATH = "C:\Program Files\Google\Chrome\Application\chrome.exe"
npx lhci autorun --config=lighthouse/lighthouserc.mobile.json
npx lhci autorun --config=lighthouse/lighthouserc.slow.json
npx lhci autorun --config=lighthouse/lighthouserc.desktop.json
cd ..; node perf\scripts\summarize-lighthouse.mjs perf-results\lighthouse-mobile perf-results\lighthouse-slow perf-results\lighthouse-desktop
```

The same steps run in CI (`.github/workflows/performance.yml`) on a GitHub-hosted Linux runner.

## Targets versus measurements

"Target" is the product goal. "Measured" is what this run produced. Field metrics (real users) do not exist yet. Rows are from the first pass; where the second pass changed a number, the row says so and the "Second pass" section has the evidence.

| Metric | Target | Measured here | Notes |
|---|---|---|---|
| LCP, mobile (simulated slow 4G, 4x CPU) | 2.5 s or less | 0.77 s (median of 5; range 0.76 to 0.80) | Lab only. One tiny page. |
| LCP, slow network (400 ms RTT, 400 kbps, 4x CPU) | 2.5 s or less | 2.01 s (range 2.01 to 2.01) | 19% under the target. This is the first profile that will fail as the app grows. |
| LCP, desktop | 2.5 s or less | 0.21 s | |
| CLS | 0.1 or less | 0.000 in all 15 runs | |
| INP | 200 ms or less | **Not measured.** INP needs real interaction and field data. | Total Blocking Time is shown as a lab proxy only. |
| TBT, mobile (lab proxy) | none set (INP target 200 ms) | First set of 5 runs: median 138 ms, range 11 to 504 ms (two runs above 200 ms). A second set a few minutes later, same configuration: median 17 ms, range 8 to 33 ms. | Noise from other processes on the laptop, not a code change. A CI gate on TBT would be flaky, so it only warns. |
| Lighthouse performance score | 90 or more | Mobile first set: median 99 (range 87 to 100); second set: 100 in all five. Slow network 98. Desktop 100. | The 87 run was a TBT spike (504 ms). |
| Accessibility, best practices, SEO scores | none set | 100, 100, 100 in all profiles | One-page skeleton. |
| Initial transfer size (compressed) | none set | After the router change (see Second pass): 106 KiB total, scripts 93 KiB. First pass was 123 KiB total, scripts 109 KiB. | Budgets in "CI gates" and "Bundle budgets". |
| API p95, common endpoints | 300 ms or less | 13.8 ms (`/api/v1/features`), 45.0 ms (`/actuator/health`, includes a database check), 17.1 ms (404 path) | k6, up to 25 concurrent users, with 0.5 s think time. Trivial endpoints. |
| Search API p95 | 500 ms or less | **Not measured.** Search does not exist yet. | |
| API 5xx / error rate | under 0.5% | 0% of 4,296 requests; all checks passed | |
| Cold start (process start to first healthy response) | none set | First pass: 7.9 to 8.4 s in four of five runs, one 17.6 s outlier. Second pass, 20 runs: median 9.5 s (default JVM) and 8.3 s (small JVM), worst 30.3 s and 23.0 s. | The outlier is real and repeatable, not a one-off. See "Startup outlier investigation". |
| First API request after start | none set | 33 ms, 36 ms, 207 ms (three default runs) | One outlier of 207 ms. |
| Memory, idle (working set) | none set | 203 to 217 MiB (five runs, both JVM settings) | `-Xmx256m` did not lower the working set: most of it is not heap. |
| Memory, under 25 concurrent users | none set | peak 291 MiB (default), 265 MiB (small JVM) | |
| CPU, one 62 s load run | none set | 30.2 CPU-seconds (default), 24.1 (small JVM) | Includes JIT warm-up. |
| Database container | none set | 44 MiB of 768 MiB after load | One tiny table-free workload. Says nothing about real queries. |

## Backend detail

k6 ran a 1-user smoke scenario (10 s) and a ramp to 10 then 25 concurrent users (about 50 s). Each iteration requests three endpoints and waits 0.5 s, so this is a closed loop of about 69 requests a second. It is not a throughput test: the server was far from saturated, and the 25-user limit comes from the script, not from the server.

| Run | Requests | Failed | p50 | p90 | p95 | p99 | max |
|---|---|---|---|---|---|---|---|
| Default JVM | 4,296 | 0% | 6.6 ms | 21.5 ms | 29.4 ms | 61.7 ms | 374.7 ms |
| Small JVM (`-Xmx256m`, serial GC) | 4,269 | 0% | 4.6 ms | 15.7 ms | 33.8 ms | 180.5 ms | 456.8 ms |

Warm sequential latency measured from PowerShell (`Invoke-WebRequest`, which has its own overhead): median 19.6 to 22 ms. k6 medians are lower (4 to 7 ms) because k6 has less per-request overhead. Compare numbers only within one tool.

## Frontend detail

Lighthouse, 5 runs per profile, median reported by `perf/scripts/summarize-lighthouse.mjs`:

| Profile | Throttling | Score | FCP = LCP | TBT | CLS | Speed Index |
|---|---|---|---|---|---|---|
| Mobile | 150 ms RTT, 1.6 Mbps, 4x CPU | 99 | 768 ms | 138 ms | 0 | 778 ms |
| Slow network | 400 ms RTT, 400 kbps, 4x CPU | 98 | 2,011 ms | 9 ms | 0 | 2,011 ms |
| Desktop | 40 ms RTT, 10 Mbps, 1x CPU | 100 | 210 ms | 0 ms | 0 | 221 ms |

Build output (gzip): main script 107.5 kB, home page 3.6 kB, CSS 2.8 kB. React 19, React Router and TanStack Query account for most of the main script.

## Second pass (2026-12-18): bundle, slow-network LCP, startup outlier

Founder review asked for budgets, route-level tracking, dependency monitoring, an explanation of the slow-network LCP and a repeatable look at the startup outlier. Everything here was measured on the same laptop with the same scripts.

### Slow-network LCP investigation

**Question:** the slow-network profile (400 ms round trip, 400 kbps, 4x CPU slowdown) gave an LCP of 2.01 s, 80% of the 2.5 s budget. What decides that number?

**Method:** repeated the profile with one setting changed at a time, three Lighthouse runs each, on the same build.

| Round trip | Throughput | CPU slowdown | LCP (median) |
|---|---|---|---|
| 400 ms | 400 kbps | 4x | 2,007 ms |
| 400 ms | 1,600 kbps | 4x | 2,006 ms |
| 400 ms | 400 kbps | 1x | 2,008 ms |
| 150 ms | 400 kbps | 4x | 911 ms |
| 200 ms | 800 kbps | 4x | 1,013 ms |

**Result:** quadrupling the bandwidth and removing the CPU slowdown changed nothing (a 1 ms difference). Changing the round trip changed LCP in proportion: about five round trips (2,007 / 400 = 5.0; 1,013 / 200 = 5.1). In this lab setup the page is latency-bound, not size-bound or CPU-bound. The five round trips are the TCP connection, the HTML request, then a second connection for the stylesheet and script, and the requests that depend on them. This lab serves plain HTTP/1.1 from localhost. A real host with TLS and HTTP/2 will have a different count (TLS adds a round trip; HTTP/2 shares one connection). That has not been measured and needs the hosting trial.

**Tests of remedies (each measured, then kept or dropped):**

| Change | Slow-network LCP | Kept? |
|---|---|---|
| Baseline (data router, 107 KiB entry script) | 2,011 ms | |
| Declarative router, `React.lazy` pages | 5,319 ms (worse) | No. `React.lazy` suspends on first render even for a preloaded module, so a loading fallback paints first and the real content arrives one tick later. |
| Same, with the page chunk preloaded before render | 5,319 to 5,525 ms (still worse) | No, same cause |
| Declarative router, preloaded page rendered directly (no lazy wrapper on first render) | 2,018 to 2,024 ms | **Yes.** Same LCP as baseline with a 17 KiB smaller entry script. |
| Home page eager in the entry bundle | 2,024 ms | No. No gain, +3 KiB in the entry. |
| Static HTML for the page content in `index.html` | FCP 2,019 ms; LCP 2,019 to 5,277 ms | No. Content in the HTML does not help while the stylesheet blocks first paint. |
| Static HTML content plus the stylesheet inlined | FCP and LCP 1,685 ms (17% better) | Not now. It needs the server to render content into HTML, which is the SEO approach A work (Task 7). |

**Conclusions:**
1. The 2.0 s result is not a file-size problem, so shrinking JavaScript alone will not fix it. It is a request-chain problem. The remedy is fewer dependent round trips: content and critical CSS in the HTML response. That is the same server-rendered summary the SEO approach (DEC-002) already requires for public pages. Recommend measuring it there.
2. Smaller bundles still matter for parse time, data cost and weaker CPUs. The router change saved 17 KiB gzip with no cost.
3. The slow-network budget has little headroom, so it stays advisory (warning) until the server-rendered path exists. It must be revisited before Task 9.
4. A measurement lesson: my first attempt made things 2.6 times worse, and only measuring showed it. Never ship a performance change without a before and after.

### Bundle composition

React DOM is the fixed cost. Measured as isolated entry bundles (gzip, library mode, so the totals differ from the app build, but the differences are comparable): React DOM alone 73.7 KiB; plus `createBrowserRouter` 107.6 KiB (+33.9); plus `BrowserRouter` and `Routes` 88.1 KiB (+14.4); plus a 3 KiB router (wouter) 76.3 KiB (+2.6); plus TanStack Query about +11 KiB. The app uses neither loaders nor actions, so the data-router API was unneeded and was replaced by the declarative API. A smaller router remains an option if the budget gets tight; it needs a decision because it changes the routing library.

### Bundle budgets and regression tracking

`frontend/bundle-budget.json` sets hard limits on gzip size; `frontend/bundle-baseline.json` records the current sizes; `npm run check:bundle` enforces both and runs in CI after the build. Growth of more than 10% over the baseline warns. Current values after the router change:

| Item | Current | Hard budget | Headroom |
|---|---|---|---|
| Entry JavaScript | 87.2 KiB | 100 KiB | 15% |
| All JavaScript | 90.9 KiB | 115 KiB | 27% |
| CSS | 2.8 KiB | 8 KiB | 184% |
| Each route chunk | HomePage 3.4 KiB, NotFoundPage 0.3 KiB | 12 KiB each | |

The gate was proven by setting a 50 KiB entry budget: the check printed the violation and exited 1. Budgets are deliberately close enough that a new library forces a conversation. Raising a budget needs a reason in the pull request.

### Dependency monitoring

`npm run check:deps` (CI) fails if a package in `package.json` is imported nowhere, and warns when the number of production packages (transitive included) grows from the baseline of 11. Proven by adding an unused package: exit 1 with the package named, plus a growth warning. Vulnerabilities are covered separately by `npm audit` and OSV-Scanner.

### Lighthouse gates, second run (final build)

| Profile | Score | FCP = LCP | TBT | CLS | Transfer |
|---|---|---|---|---|---|
| Mobile | 94 (range 90 to 99) | 768 ms | 296 ms (warn, over 200) | 0 | 106 KiB |
| Slow network | 97 | 2,018 ms | 116 ms | 0 | 106 KiB |
| Desktop | 100 | 210 ms | 0 ms | 0 | 106 KiB |

All error gates passed. TBT medians across sets on this machine ranged from 9 to 296 ms with identical code, which is why it only warns.

### Startup outlier investigation (timeboxed)

**Question:** why did one run take 17.6 s when the others took about 8 s?

**Method:** 10 more runs per JVM setting through `Measure-Backend.ps1`, then log analysis of a slow and a fast run, then a system probe.

| Setting | Cold start per run (ms) | Median | Worst |
|---|---|---|---|
| Default JVM | 8,989 11,053 8,253 14,093 16,822 30,335 9,592 8,824 8,382 9,371 | 9.5 s | 30.3 s |
| `-Xmx256m`, serial GC | 7,877 7,962 8,261 7,841 8,342 7,738 8,796 11,701 22,423 22,998 | 8.3 s | 23.0 s |

Four of ten default runs and two of ten small-JVM runs took more than 11 s. The outlier is common, not rare.

**Where the time goes (slow run 26.2 s against fast run 7.7 s, from the application log):** the time is spread across every phase. Spring context start to Tomcat ready took 12.9 s against 3.0 s, Hikari pool start came 5 s late, and even a pure in-memory step like Flyway validation took 0.8 s against 0.3 s. Database wait time did not grow. That signature (every CPU-bound phase slower by 3 to 4 times, I/O wait unchanged) points at the host CPU running slow, not at the application, the database or the network.

**Supporting evidence from the probe:** during the probe runs the processor reported a current clock of 991 MHz in every sample while its maximum is 1,190 MHz as reported by Windows (the chip is a 4-core Core i5-1035G1 with a 1.0 GHz base clock; Windows reports the base speed, so the 3.6 GHz turbo that would explain fast runs cannot be confirmed from these counters). System CPU was 75 to 94% and the JVM used 50 to 71 CPU-seconds per start against about 8 in normal runs. Because the probe sampled counters every 0.5 s, it slowed the start itself (20 to 38 s), so those probe timings are not comparable with the table above.

**Status: UNRESOLVED, most likely host CPU frequency or contention on a power-limited laptop.** Not confirmed: I did not capture the clock speed during fast runs. Not an application defect on current evidence: nothing in the logs shows a slow step in our code. `Measure-Backend.ps1` now records CPU name and current clock for every run, so the next measurements can test the idea (slow runs should show a low clock). Windows Defender real-time scanning is on and is another untested candidate; testing it needs a scan exclusion, which I did not add. Do not infer server startup time from this laptop; measure it on the host (hosting validation plan, row 1). The timebox is used up.

### GitHub Actions results (Linux runner, commit 8d0b09d, three identical attempts)

The performance workflow ran on GitHub-hosted `ubuntu-latest` with a PostgreSQL 18 service container: one job on `377ce00`, three attempts (one workflow run, three jobs) on `8d0b09d`, and one job on `08fb6cd`. That is 3 workflow runs and 5 job executions, all of which passed every gate. The numbers below come from the three attempts on `8d0b09d`. Numbers come from the annotations the workflow prints (artifacts need a login, so I could not read them).

| Metric | Attempt 1 | Attempt 2 | Attempt 3 | This laptop (2nd pass) |
|---|---|---|---|---|
| Mobile LCP (median of 5) | 756 ms | 757 ms | 756 ms | 768 ms |
| Slow-network LCP | 2,005 ms | 2,005 ms | 2,004 ms | 2,018 ms |
| Desktop LCP | 205 ms | 205 ms | 205 ms | 210 ms |
| Mobile performance score (median) | 100 | 100 | 100 | 94 |
| Mobile TBT median / worst single run | 0 / 198 ms | 0 / 11 ms | 0 / 249 ms | 296 ms median |
| CLS | 0 | 0 | 0 | 0 |
| k6 requests, errors | 4,539, 0% | 4,539, 0% | 4,545, 0% | 4,296, 0% |
| k6 p95, all endpoints / features | 3.3 ms / 2.0 ms | 3.3 ms / 2.2 ms | 2.8 ms / 1.7 ms | 29 ms / 14 ms |
| Backend cold start (process to healthy) | 3.7 s | 3.2 s | 2.8 s | 8 to 30 s |
| Backend resident memory after load | 276.8 MiB | 280.2 MiB | 277.7 MiB | 203 to 291 MiB |

**What this says:**
- The LCP gates are stable on runners: 1 to 3 ms spread across attempts. Latency-bound profiles are deterministic, which is why they work as gates.
- TBT is not stable (median 0 ms but single-run spikes of 198 and 249 ms), confirming it should stay advisory.
- The backend starts in 2.8 to 3.7 s on a GitHub runner, against a 9.5 s median and 30 s worst case on the laptop. That supports, but does not prove, the host-CPU explanation for the laptop outliers. The runner is not the production host.
- Five passing job executions (3 workflow runs) show the gates do not flap on this skeleton. They do not show the gates will stay stable as pages and queries are added. Re-assess after Task 9.
- Negative path: a deliberately impossible budget made Lighthouse CI and the bundle check fail locally (exit 1). A failure in GitHub Actions itself has not been exercised; the first real regression will show it.
- The workflow now runs one attempt per push (the matrix can be widened again in one line). It also fails the job if k6 thresholds fail.
## Findings to act on later (not fixed in this task)

1. **Static asset caching is not configured.** Responses carry no `Cache-Control`; Lighthouse flags it (score 50). Fingerprinted files under `/assets/` should be cacheable for a year and `index.html` should revalidate. Belongs to the task that makes Spring Boot serve the SPA (DEC-002, Task 7).
2. **The backend does not serve the SPA yet.** The baseline used a `static-locations` override. Deep links (client routes such as `/projects/1`) need a fallback to `index.html`; today they return the API's 404 JSON.
3. **Render-blocking CSS and a request chain.** HTML, then script, then page chunk, then API call. Lighthouse scores both insights 0. Cost is small now. Revisit when the first real page exists (inline critical CSS, preload the route chunk).
4. **Unused JavaScript (about 57 KiB uncompressed on the home page).** Expected for a skeleton.
5. **The favicon is 9.5 KiB.** It is the Vite template icon. Replace it with a small SVG.
6. **`/actuator/health` is the slowest endpoint** (p95 45 ms) because it checks the database. Fine for a probe. Do not poll it from the browser.
7. **JVM start is 7 to 8 s on this laptop.** On a small virtual server it will be at least this slow. It matters for deploy restarts, not for users, as long as the pilot runs on an always-on server. It rules out platforms that scale to zero and suspend the backend.
8. **`-Xmx256m` saves nothing measurable here.** Do not tune the JVM until a measurement on the real host says to.

## CI gates (regression checks, not product claims)

`.github/workflows/performance.yml` runs Lighthouse (three profiles, five runs, median run) and the k6 test against the backend serving the built frontend with a PostgreSQL service. A gate fails the job; a warning does not.

| Check | Gate | Why this value |
|---|---|---|
| Mobile performance score | error below 90 | Target is 90; measured median 99 |
| Mobile and desktop LCP | error above 2,500 ms | Product target; measured 0.77 s and 0.21 s |
| CLS, all profiles | error above 0.1 | Product target; measured 0 |
| Mobile accessibility score | error below 95 | Accessibility is a requirement; measured 100 |
| Script transfer size (Lighthouse, actual transfer) | error above 120 KiB | Measured 93 KiB after the router change. The check:bundle budget is the primary control; this is a second line on real transfer size. |
| Total transfer size | error above 140 KiB | Measured 106 KiB |
| Slow-network LCP and score | warn only | Measured 2.02 s is close to the 2.5 s target and is latency-bound (see the investigation). It becomes a gate when server-rendered content exists. |
| Mobile TBT | warn above 200 ms | Noisy; not a reliable gate |
| Best practices and SEO | warn below 90 | Measured 100 |
| k6 | error if failed requests are 0.5% or more, or p95 of any endpoint is 300 ms or more, or checks fall to 99.9% or less | Product targets |

The gate was tested by setting a deliberately impossible script budget (1,000 bytes): `lhci` exited with code 1 and printed the failing audit. CI runners are shared machines, so expect more variance than on a laptop. If a gate flaps, raise the run count before loosening a threshold.

## Not measured yet

Real-user metrics, INP, search latency, image and upload performance, behavior on a real phone, throughput limits, a database under realistic data volume (`EXPLAIN ANALYZE` needs real queries), and anything on the future host. The hosting decision needs a trial on the chosen provider; see [hosting-evaluation.md](hosting-evaluation.md).

## Task 3 check: jobs and email added (2026-12-18)

Task 3 adds the job worker (2 threads, a poller and a maintenance thread), the mail libraries (`spring-boot-starter-mail`, `angus-mail`) and about 40 classes. It adds no page and no HTTP endpoint, so Lighthouse and API timings were not re-run: nothing a user loads changed. The packaged jar is 28.3 MiB. I did not record the previous jar size, so there is no size comparison.

Five sequential runs of `Measure-Backend.ps1` (default JVM, `local` profile, jobs enabled with the default `none` email provider, nothing else running, CPU clock 991 MHz in every run), same laptop as the baseline:

| Metric | Task 3 runs (5) | Baseline (Second pass) |
|---|---|---|
| Cold start to first healthy response | 8.9, 10.5, 10.5, 11.4, 12.1 s; median 10.5 s | median 9.5 s over 20 runs, range 8.3 to 30.3 s |
| Spring-reported start | 7.2 to 10.4 s | not recorded per run in this form |
| First API request | 26.9 to 60.1 ms | 33, 36, 207 ms (three runs) |
| Warm sequential latency, median of 50 | 19.6 to 23.6 ms | 19.6 to 22 ms |
| Idle working set | 197 to 210 MiB | 203 to 217 MiB |

**Reading:** idle memory and warm latency are unchanged within the spread. Cold start is about 1 s above the baseline median, which is inside the unexplained variance of RISK-016 (5 runs against 20, a baseline range that reaches 30 s). Five runs cannot show whether that second is real. If it is real, the new beans and the Flyway V2 migration are the obvious suspects. It is not treated as a regression and not treated as proof of none. Cold and warm are reported separately above. Nothing was run under load: the queue was idle.

The query timings for the new tables are in [jobs-and-email.md](jobs-and-email.md).
