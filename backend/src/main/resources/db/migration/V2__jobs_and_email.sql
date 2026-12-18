-- Task 3: background jobs and email outbox. See .kiro/specs/email-and-jobs/design.md.
-- Applied migrations are append-only: add V3 for changes, never edit this file.

CREATE TABLE job (
    id           bigserial PRIMARY KEY,
    type         text        NOT NULL CHECK (type ~ '^[a-z][a-z0-9._-]{0,62}$'),
    dedupe_key   text        CHECK (dedupe_key IS NULL OR length(dedupe_key) <= 200),
    payload      jsonb       NOT NULL DEFAULT '{}',
    status       text        NOT NULL DEFAULT 'PENDING'
                 CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'DEAD')),
    run_at       timestamptz NOT NULL DEFAULT now(),
    attempts     int         NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    max_attempts int         NOT NULL CHECK (max_attempts BETWEEN 1 AND 20),
    locked_until timestamptz,
    lease_token  uuid,
    last_error   text        CHECK (last_error IS NULL OR length(last_error) <= 500),
    created_at   timestamptz NOT NULL DEFAULT now(),
    finished_at  timestamptz,
    CONSTRAINT job_running_has_lease
        CHECK (status <> 'RUNNING' OR (locked_until IS NOT NULL AND lease_token IS NOT NULL)),
    CONSTRAINT job_finished_has_time
        CHECK (status NOT IN ('SUCCEEDED', 'DEAD') OR finished_at IS NOT NULL)
);

-- One live job per (type, key). Rows are purged after retention, after which the key can be reused.
CREATE UNIQUE INDEX job_dedupe ON job (type, dedupe_key) WHERE dedupe_key IS NOT NULL;
-- Claim and idle-poll queries touch only runnable rows. Measured: 12.8 ms without, 0.24 ms with, on 100,000 finished rows.
CREATE INDEX job_runnable ON job (run_at, id) WHERE status IN ('PENDING', 'RUNNING');
-- Retention cleanup finds finished rows through this index.
CREATE INDEX job_finished ON job (finished_at) WHERE status IN ('SUCCEEDED', 'DEAD');

CREATE TABLE email_message (
    id                  bigserial PRIMARY KEY,
    idempotency_key     text        NOT NULL UNIQUE CHECK (length(idempotency_key) <= 200),
    message_type        text        NOT NULL
                        CHECK (message_type IN ('VERIFICATION', 'PASSWORD_RESET', 'NOTIFICATION', 'SYSTEM')),
    category            text        NOT NULL CHECK (category IN ('SECURITY', 'NOTIFICATION')),
    template            text        NOT NULL,
    recipient           text,
    params              jsonb,
    -- HMAC-SHA256 (secret kept outside the database) used only to count messages per address or requester.
    recipient_hash      bytea,
    requester_hash      bytea,
    status              text        NOT NULL DEFAULT 'PENDING'
                        CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'BLOCKED', 'THROTTLED', 'SUPPRESSED')),
    provider_message_id text,
    created_at          timestamptz NOT NULL DEFAULT now(),
    finished_at         timestamptz,
    -- A message cannot become terminal while it still holds an address or parameters (SEC-EMAIL-002).
    CONSTRAINT email_terminal_scrubbed
        CHECK (status = 'PENDING' OR (recipient IS NULL AND params IS NULL AND finished_at IS NOT NULL)),
    CONSTRAINT email_pending_has_recipient
        CHECK (status <> 'PENDING' OR recipient IS NOT NULL)
);

CREATE INDEX email_throttle_recipient ON email_message (recipient_hash, message_type, created_at)
    WHERE recipient_hash IS NOT NULL;
CREATE INDEX email_throttle_requester ON email_message (requester_hash, message_type, created_at)
    WHERE requester_hash IS NOT NULL;
-- Only accepted messages count toward the global limit, so only they are indexed. Rows written while a flood is
-- being throttled stay out of this index and cannot slow the count (measured: 23 ms with them in, see jobs-and-email.md).
CREATE INDEX email_throttle_global ON email_message (message_type, created_at)
    WHERE status IN ('PENDING', 'SENT', 'FAILED', 'BLOCKED');
CREATE INDEX email_finished ON email_message (finished_at) WHERE finished_at IS NOT NULL;
-- Hashes are only needed for the one-hour throttle window; the maintenance task clears them after 24 hours.
CREATE INDEX email_hash_expiry ON email_message (created_at)
    WHERE recipient_hash IS NOT NULL OR requester_hash IS NOT NULL;
-- Messages stuck in PENDING (for example after a lost job) are found and scrubbed through this index.
CREATE INDEX email_pending ON email_message (created_at) WHERE status = 'PENDING';
