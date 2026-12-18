-- Baseline. Trigram search for discovery (see docs/engineering/performance.md, search p95 budget).
-- pg_trgm is a trusted extension, so a non-superuser database owner can create it.
CREATE EXTENSION IF NOT EXISTS pg_trgm;
