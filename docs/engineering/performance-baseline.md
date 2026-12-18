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

"Target" is the product goal. "Measured" is what this run produced. Field metrics (real users) do not exist yet.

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
| Initial transfer size (compressed) | none set | 123 KiB total: scripts 109 KiB, CSS 3 KiB, favicon 9.5 KiB, document 0.8 KiB | Budget set from this baseline, see "CI gates". |
| API p95, common endpoints | 300 ms or less | 13.8 ms (`/api/v1/features`), 45.0 ms (`/actuator/health`, includes a database check), 17.1 ms (404 path) | k6, up to 25 concurrent users, with 0.5 s think time. Trivial endpoints. |
| Search API p95 | 500 ms or less | **Not measured.** Search does not exist yet. | |
| API 5xx / error rate | under 0.5% | 0% of 4,296 requests; all checks passed | |
| Cold start (process start to first healthy response) | none set | 7.9 s, 8.3 s, 8.4 s (default JVM); 8.3 s and 17.6 s (small JVM) | Spring reports 6.6 to 6.9 s itself. The 17.6 s run is unexplained noise; it was not repeated to hide it. |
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
| Script transfer size | error above 160 KiB | Measured 109 KiB (about +46% headroom). When exceeded, someone must decide, not just raise it. |
| Total transfer size | error above 220 KiB | Measured 123 KiB |
| Slow-network LCP and score | warn only | Measured 2.01 s is close to the 2.5 s target; this profile should be watched before it is enforced |
| Mobile TBT | warn above 200 ms | Noisy; not a reliable gate |
| Best practices and SEO | warn below 90 | Measured 100 |
| k6 | error if failed requests are 0.5% or more, or p95 of any endpoint is 300 ms or more, or checks fall to 99.9% or less | Product targets |

The gate was tested by setting a deliberately impossible script budget (1,000 bytes): `lhci` exited with code 1 and printed the failing audit. CI runners are shared machines, so expect more variance than on a laptop. If a gate flaps, raise the run count before loosening a threshold.

## Not measured yet

Real-user metrics, INP, search latency, image and upload performance, behavior on a real phone, throughput limits, a database under realistic data volume (`EXPLAIN ANALYZE` needs real queries), and anything on the future host. The hosting decision needs a trial on the chosen provider; see [hosting-evaluation.md](hosting-evaluation.md).
