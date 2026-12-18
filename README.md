# BuildLoft

Creator-first platform where students, developers and technical innovators publish real projects, get structured feedback, and are discovered by collaborators and businesses. External deals stay off-platform.

**Status:** Early development. Tasks 2a, 2b are complete and 2c (performance baseline and hosting evaluation) is implemented; see [docs/progress.md](docs/progress.md). See [docs/progress.md](docs/progress.md).

**Owner:** Piyush Ghoshi

## Where to read

1. [docs/README.md](docs/README.md): documentation index.
2. [docs/decision-log.md](docs/decision-log.md): what is decided, proposed and open.
3. [docs/mvp-scope.md](docs/mvp-scope.md): what is in and out of each release.
4. [docs/roadmap.md](docs/roadmap.md): task order, estimates, hosting evaluation.
5. [instructions.md](instructions.md): original engineering agreement (not edited). Where it conflicts with the decision log, the decision log wins.

## Run locally (Windows, PowerShell)

Requirements: JDK 21, Node 22.12+ or 24, npm, Docker (tests and the local database use PostgreSQL 18 in a container).

One-time: copy `.env.example` to `.env` and set `BUILDLOFT_DB_PASSWORD`. `.env` is git-ignored.

Database (host port 5433, loopback only):

    docker compose up -d --wait db

Backend (port 8080). Maven uses `JAVA_HOME`, so point it at JDK 21 first. `mvnw test` starts its own throwaway PostgreSQL container and does not need the compose database:

    $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
    cd backend
    .\mvnw.cmd test
    .\mvnw.cmd spring-boot:run

Flyway applies `backend/src/main/resources/db/migration` on startup. Applied migrations are append-only: add a new `V<n>__name.sql`, never edit an applied one.

Local mail (optional, started only when you ask). Mailpit catches mail and delivers nothing; its ports are bound to 127.0.0.1:

    docker compose --profile mail up -d --wait mailpit
    $env:SPRING_PROFILES_ACTIVE = "local,mailpit"
    .\mvnw.cmd spring-boot:run        # from backend/
    # inbox: http://localhost:8025
    docker compose --profile mail stop mailpit

Without the `mailpit` profile the email provider is `none` and nothing is sent. Outside production, recipients must be on the allow-list (`*.test`, `example.com`, `example.org`, `example.net`, `localhost`). See `docs/engineering/jobs-and-email.md`.

Frontend (port 5173, proxies `/api` to the backend):

    cd frontend
    npm ci
    npm run lint
    npm test
    npm run build
    npm run dev

Performance checks (Lighthouse CI and k6, Docker needed for k6): see `docs/engineering/performance-baseline.md` for the commands and measured results.

Configuration lives in `backend/src/main/resources/application*.yml` and environment variables. See `.env.example`.
