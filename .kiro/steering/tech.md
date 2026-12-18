# BuildLoft technical baseline

Proposed stack, subject to verifying versions in official docs before use:
- Backend: Java 21 LTS, Spring Boot, Spring Security, Spring Data JPA, Maven Wrapper, REST with DTOs and Bean Validation, OpenAPI.
- Frontend: React, TypeScript, Vite, Tailwind CSS, TanStack Query, route-based code splitting.
- Data: PostgreSQL, Flyway migrations, constraints and transactions for invariants. `pg_trgm` and full-text search for discovery.
- Jobs and email: PostgreSQL jobs table, leases with fencing tokens on the database clock, bounded in-process workers, capped retries with jittered backoff (DEC-016, `.kiro/specs/email-and-jobs/`). Delivery is at-least-once, so handlers are idempotent. Email goes through a provider interface; default provider is `none`; Mailpit for local testing only.
- Media: S3-compatible storage (local mock in development).
- Hosting: leading candidate is one Indian-region VPS with Docker Compose and Caddy (DEC-015, provisional). No purchase, deployment or trial without approval.
- Domain: undecided. Read every URL, sender identity, CORS origin, cookie and canonical setting from configuration (DEC-017).

## Architecture
One deployable modular monolith. Modules: identity, profile, project, discovery, community, reputation, moderation, notification, optional ai; later requirements, connections, matching, billing. Package by feature. Public APIs use DTOs, never entities. SEO approach A: Spring Boot serves metadata and readable summaries for public routes from the same public DTO the React app uses.

## Conventions
- Constructor injection. Centralized exception handling with a standard error contract. Config validated at startup; no hardcoded fees, thresholds, limits or model IDs (use versioned settings).
- UTC internally. Pagination and bounded responses everywhere.
- Flyway migrations are append-only once applied. No destructive migration without a backup plan and approval.
- No Kafka, Kubernetes, Redis, Elasticsearch, vector database, GraphQL or microservices without an ADR with measured need.
- Use the Maven Wrapper and lockfile installs (`npm ci`).
