# Progress

Status values: NOT STARTED, IN PROGRESS, BLOCKED, IMPLEMENTED, VERIFIED, COMPLETED. A checkbox is not proof; evidence is listed.

| Task | Status | Evidence |
|---|---|---|
| 1 Docs, decision log, steering, preflight | COMPLETED (founder approval 2026-12-18) | Files below; review evidence below; dossier copy hash matches the original |
| 2a Skeleton and conventions | IMPLEMENTED, awaiting founder review | See "Task 2a report" below. Backend 14 tests pass, frontend 6 tests pass, lint clean, build passes. |
| 2b Flyway, Testcontainers, CI, dependency scanning | IMPLEMENTED (unverified in GitHub), awaiting founder review | See "Task 2b report" below. Backend 18 tests pass against real PostgreSQL 18. CI workflows are not run: no GitHub repository exists. |
| 2c Performance baseline harness, hosting spike | NOT STARTED | No purchases without approval |
| 3 to 18, business stage | NOT STARTED | |

## Task 2b report (2026-12-18)

**Spec IDs:** DEC-013, DEC-011 (dependency scanning), tech baseline (Flyway, Testcontainers, PostgreSQL).

**Built:**
- Backend: `spring-boot-starter-jdbc`, `spring-boot-starter-flyway`, `flyway-database-postgresql`, PostgreSQL driver. JPA is not added yet (no entities until Task 4). Migration `V1__baseline.sql` enables `pg_trgm`.
- Tests: `PostgresTestConfig` starts `postgres:18` through Testcontainers with `@ServiceConnection`; full-context tests import it. `DatabaseMigrationTest` checks that migrations succeed on an empty database, that `pg_trgm` works, that the session zone is UTC, and the PostgreSQL major version.
- Local database: `docker-compose.yml` (postgres:18, loopback port 5433, 768 MB memory cap, healthcheck, password required from git-ignored `.env`). `application-local.yml` reads `../.env`.
- CI (`.github/workflows/ci.yml`): backend `mvnw verify` on Java 21; frontend `npm ci`, lint, test, build, `npm audit --omit=dev --audit-level=high`. Action versions checked on the GitHub releases API: checkout v7, setup-java v6, setup-node v7.
- Dependency scanning: OSV-Scanner reusable workflows v2.8.0 (PR diff scan; full scan on main and weekly), SARIF upload off so it also works on a private repository. Dependabot weekly for Maven, npm, GitHub Actions and docker-compose.

**Defect found and fixed:** the first database test failed with `invalid value for parameter "TimeZone": "Asia/Calcutta"`. The PostgreSQL driver sends the JVM zone and PostgreSQL 18 rejects this legacy alias. The app now sets the JVM default zone to UTC in a static initializer (matches the UTC-internally rule). A test asserts it. Without this, the app would fail to start on any machine set to India time.

**Also found:** another container (`afora-postgres`) already uses port 5432, so BuildLoft's database uses 5433. I did not touch the other container. Files written by Windows PowerShell's `Set-Content -Encoding utf8` had a byte-order mark that broke Java compilation. I stripped it from 22 files.

**Tests run:**
- Backend `mvnw clean test` on JDK 21: 18 passed, 0 failed (error contract 6, property validation 5, feature flags and health 2, migrations and database 4, context load 1). Real PostgreSQL 18 through Testcontainers.
- Manual: `docker compose up -d --wait db` reached healthy. The packaged jar started with the local profile, applied V1 (`flyway_schema_history`: version 1, baseline, success), and `/actuator/health` returned UP.
- Frontend again after the BOM strip: lint exit 0, 6 tests passed, build passed, audit 0 vulnerabilities.
- YAML syntax of the workflows, Dependabot file, compose file and Spring config parsed without errors.
- **Not run:** the GitHub Actions workflows, OSV-Scanner and Dependabot (there is no GitHub repository, and nothing is pushed). Local OSV scan of `pom.xml` not run (tool not installed). No `EXPLAIN ANALYZE` (no application queries yet).

**Performance and resources (this machine, one run each):** Database container idle with the migration applied: 36 MiB of 768 MiB, 0.07% CPU. First Spring context start with a Testcontainers database, image already cached: about 14 s. The first run that pulled the image took longer and was not timed. No endpoint timings were re-measured.

**Security findings:** the database port is bound to loopback only. The password comes from a git-ignored `.env` and compose refuses to start without it. No secret is in a tracked file (`.env` shows as ignored). CI workflow permissions are `contents: read`. Actions are pinned to major versions, not commit SHAs; pinning to SHAs is a later hardening step.

**GitHub (2026-12-18):** founder created `piyush-ghoshi/BuildLoft` (private or unreadable without login; the API returns 404 to unauthenticated requests) and committed `README.md` as `d179df5`. With approval, commit `799640a` ("Task 1 docs, Task 2a skeleton, Task 2b database and CI", 66 files) was pushed to `main`. The repository was then made public, so Actions results are readable through the GitHub API (this machine has no `gh` CLI or token).

**GitHub Actions results for `799640a` (read 2026-12-18):** CI on `main`: success (backend 18 tests on Linux with Testcontainers, frontend lint, test, build, audit). CI on Dependabot PR #1: success. Dependency vulnerability scan: `startup_failure` on push and on PR #1. Cause: the OSV-Scanner reusable workflow requests `security-events: write`, and the caller granted less (confirmed in the v2.8.0 workflow source). Fix: job-level `permissions` in `dependency-scan.yml`. Dependabot is working: it opened PR #1 (Maven wrapper 3.10.2 to 3.10.3), not merged.

**Open issues and decisions needed:**
1. Verify the fixed dependency scan on `main`. Dependabot PRs get a restricted token, so the PR scan may still fail there. Until the scan runs, the scanning part of 2b stays unverified.
2. PR #1 (Maven wrapper bump): merge only after founder approval.
3. Whether to upload scan results to the GitHub Security tab (currently off).
3. The `afora-postgres` container uses port 5432 on this machine. It is outside this project.
4. RISK-013: Docker Desktop total memory use is still not measured; only the BuildLoft container is (36 MiB idle).

**Status:** IMPLEMENTED (database, migrations and tests verified locally; CI and scanning not verified). **Recommended next task:** 2c (performance baseline harness and hosting spike, no purchases), or create the GitHub repository first so 2b can be verified.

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
