# Progress

Status values: NOT STARTED, IN PROGRESS, BLOCKED, IMPLEMENTED, VERIFIED, COMPLETED. A checkbox is not proof; evidence is listed.

| Task | Status | Evidence |
|---|---|---|
| 1 Docs, decision log, steering, preflight | COMPLETED (founder approval 2026-12-18) | Files below; review evidence below; dossier copy hash matches the original |
| 2a Skeleton and conventions | IMPLEMENTED, awaiting founder review | See "Task 2a report" below. Backend 14 tests pass, frontend 6 tests pass, lint clean, build passes. |
| 2b Flyway, Testcontainers, CI, dependency scanning | COMPLETED (all mandatory criteria passed; see criteria table) | See "Task 2b report" below. 20 backend tests pass against real PostgreSQL 18 locally; CI and the dependency scan passed on `main` in GitHub Actions. Two non-mandatory checks were not executed (listed in the table). |
| 2c Performance baseline harness, hosting spike | IMPLEMENTED (CI workflow not yet run on GitHub), awaiting founder review | See "Task 2c report" below. Lighthouse and k6 measured locally; hosting evaluation written; nothing purchased. |
| 3 to 18, business stage | NOT STARTED | |

## Task 2c report (2026-12-18)

**Spec IDs:** DEC-013, DEC-014 (proposed), DEC-015 (proposed). Founder approval for 2c given after 2b passed.

**Built:**
- `perf/` package: Lighthouse CI 0.18 configs for three profiles (mobile simulated slow 4G, slow network 400 ms and 400 kbps, desktop) with assertions as regression gates; `k6/smoke.js` (1 user for 10 s, then ramp to 10 and 25 users); `scripts/Measure-Backend.ps1` (cold start, first request, memory, CPU, k6, database container); `scripts/summarize-lighthouse.mjs`. `perf/package-lock.json` is separate from the frontend's; `npm audit` and an OSV scan of it found 0 vulnerabilities.
- Backend: `server.compression` enabled (1 KB minimum) so transfer sizes match production.
- `.github/workflows/performance.yml`: builds the frontend and jar, starts the backend with a PostgreSQL service, runs the three Lighthouse profiles and k6, writes a job summary, uploads results. Triggers on pull requests and pushes that touch backend, frontend or perf, and manually.
- Docs: `docs/engineering/performance-baseline.md`, `docs/engineering/hosting-evaluation.md`; DEC-014 and DEC-015 PROPOSED in the decision log; roadmap cost notes and hosting section updated.

**Measured (this laptop, details and caveats in the baseline doc):**
- LCP mobile 0.77 s, slow network 2.01 s, desktop 0.21 s; CLS 0 in all 15 runs; performance score 98 to 100 (one mobile run 87 from a TBT spike). TBT is noisy (median 138 ms in one set, 17 ms in the next); INP is not measured.
- API: 4,296 requests, 0% errors, p95 29.4 ms overall, 13.8 ms for the features endpoint (25 concurrent users, closed loop with 0.5 s think time, not a throughput test).
- Cold start 7.9 to 8.4 s in four of five runs (one run took 17.6 s, unexplained). Memory 203 to 217 MiB idle, peak 291 MiB under load. Database container 44 MiB.
- Round-trip time from this machine: Mumbai 61 to 73 ms, Singapore 135 to 146 ms, Frankfurt about 200 ms, N. Virginia 292 ms.

**Tests run:**
- Backend `mvnw clean test`: 20 passed, 0 failed (after the compression change).
- Lighthouse: 5 runs in each of 3 profiles with assertions on, all gates passed. Gate verified to fail: with a 1,000-byte script budget, `lhci` exited 1 and named the audit.
- k6 thresholds passed in both JVM configurations.
- YAML of the new workflow parsed.
- **Not run:** the performance workflow on GitHub (nothing pushed), so the Linux runner path (Chrome, `chmod` for the k6 volume, service container) is unverified. No test on a real phone. No test on any hosting provider. No restore rehearsal. INP, search and upload performance cannot be measured yet.

**Security and performance findings:** no secrets in new files (the local database password was searched for and not found); the CI database password is a throwaway per-run value on an ephemeral runner. Performance findings are listed in the baseline doc: no cache headers on static files, SPA not yet served by the backend with a client-route fallback, render-blocking chain, 57 KiB unused JavaScript, a 9.5 KiB favicon, and slow-network LCP at 2.01 s is already 80% of the 2.5 s budget.

**Open issues and decisions needed:**
1. Approve pushing the 2c commits so the performance workflow runs on GitHub. Until it runs, the CI part of 2c stays unverified.
2. Decide DEC-014 (gates) and DEC-015 (hosting). Approving DEC-015 does not authorize a purchase; the one-day trial (ceiling INR 100) needs a separate approval.
3. Pilot cost estimate changes from INR 0 to 1,000 to INR 1,000 to 1,500 a month before tax. DEC-006's free-tier-first rule is revised for the pilot server only.
4. The cold-start outlier (17.6 s) was not reproduced.

**Status:** IMPLEMENTED. **Next:** none started. Candidates: the one-day hosting trial, or Task 3 (email and jobs infrastructure).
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
- Frontend again after the BOM strip: lint exit 0, 6 tests passed, build passed, audit 0 vulnerabilities.
- YAML syntax of the workflows, Dependabot file, compose file and Spring config parsed without errors.
- GitHub Actions on `main` (read through the public API): CI success; SBOM job success; OSV-Scanner job success including "Upload to code-scanning".
- Local OSV-Scanner v2.8.0 in Docker on the SBOM (69 packages) and `package-lock.json` (197 packages): 0 known vulnerabilities.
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
- Frontend: `npm run lint` clean, `npm test` 6 passed, `npm run build` passed, `npm audit --omit=dev` found 0 vulnerabilities.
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
