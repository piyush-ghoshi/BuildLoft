-- Task 4 subtask 4: throttle counters, known networks and recovery grants. See .kiro/specs/identity/design.md
-- ("Throttling", "Recovery after reset", Data Models). Applied migrations are append-only: add V6 for changes.

-- Two-window counters (FR-ID-078, FR-ID-174). One row per scope, key and fixed window; a ceiling admits a request only
-- while this window's count plus the previous window's count stays below the limit. Every statement touches the rows of
-- one key, so no row is shared by all requests. Keys are HMAC-SHA256 values (or two of them joined, or an account
-- identifier), never a raw address. Rows are removed two of the longest windows after they start.
CREATE TABLE auth_throttle (
    scope        text        NOT NULL CHECK (scope ~ '^[a-z][a-z0-9-]{0,63}$'),
    key          bytea       NOT NULL CHECK (length(key) BETWEEN 8 AND 64),
    window_start timestamptz NOT NULL,
    count        integer     NOT NULL CHECK (count >= 0),
    CONSTRAINT auth_throttle_pkey PRIMARY KEY (scope, key, window_start)
);

CREATE INDEX auth_throttle_window ON auth_throttle (window_start);

-- Networks an account logged in from successfully in the last 7 days (FR-ID-073). Protected mode lets these through
-- under the per-pair failure limit. At most 10 per account (enforced by the application), cleared at reset and change.
CREATE TABLE known_network (
    account_id      bigint      NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    network_key     bytea       NOT NULL CHECK (length(network_key) = 32),
    last_success_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT known_network_pkey PRIMARY KEY (account_id, network_key)
);

CREATE INDEX known_network_last_success ON known_network (last_success_at);

-- One-use recovery grants created by a password reset (FR-ID-175). Only the SHA-256 of the cookie value is stored.
-- A grant is bound to the account and to the credentials version the reset created; it works once, until expires_at,
-- and is burned after a configured number of failed logins.
CREATE TABLE recovery_grant (
    grant_hash          bytea       PRIMARY KEY CHECK (length(grant_hash) = 32),
    account_id          bigint      NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    credentials_version bigint      NOT NULL CHECK (credentials_version >= 0),
    created_at          timestamptz NOT NULL DEFAULT now(),
    expires_at          timestamptz NOT NULL,
    used_at             timestamptz,
    failures            integer     NOT NULL DEFAULT 0 CHECK (failures >= 0),
    CONSTRAINT recovery_grant_expiry CHECK (expires_at > created_at)
);

CREATE INDEX recovery_grant_expires ON recovery_grant (expires_at);
-- Invalidation by account (reset, password change) and the cascade from account deletion select through this.
CREATE INDEX recovery_grant_account ON recovery_grant (account_id);
