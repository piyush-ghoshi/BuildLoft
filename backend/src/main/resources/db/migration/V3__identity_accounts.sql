-- Task 4 subtask 2: accounts, policy records and security events. See .kiro/specs/identity/design.md (Data Models).
-- Applied migrations are append-only: add V4 for changes, never edit this file.

-- The login identity only. No profile data, no role and no capability column (FR-ID-140, FR-ID-160).
CREATE TABLE account (
    id                        bigserial   PRIMARY KEY,
    -- Lowercased in the application (identity AccountEmail). The checks keep every stored value in that form, so the
    -- plain unique constraint is case-insensitive (FR-ID-002). ASCII only, as the Task 3 address validator requires.
    email_normalized          text        NOT NULL,
    -- Argon2id encoded hash (subtask 3). Nullable so a later sign-in method can exist without a password (FR-ID-140).
    password_hash             text        CHECK (password_hash IS NULL OR length(password_hash) BETWEEN 1 AND 512),
    state                     text        NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'DISABLED')),
    email_verified_at         timestamptz,
    unverified_delete_at      timestamptz,
    expiry_warned_at          timestamptz,
    policy_acceptance_pending boolean     NOT NULL DEFAULT false,
    credentials_version       bigint      NOT NULL DEFAULT 0 CHECK (credentials_version >= 0),
    created_at                timestamptz NOT NULL DEFAULT now(),
    updated_at                timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT account_email_unique UNIQUE (email_normalized),
    CONSTRAINT account_email_normalized CHECK (
        length(email_normalized) BETWEEN 3 AND 254
        AND octet_length(email_normalized) = char_length(email_normalized)
        AND email_normalized = lower(email_normalized COLLATE "C")
        AND email_normalized !~ '\s'
        AND position('@' IN email_normalized) > 1),
    -- An email-verified account is never scheduled for deletion (FR-ID-016, D-17).
    CONSTRAINT account_verified_not_scheduled CHECK (email_verified_at IS NULL OR unverified_delete_at IS NULL),
    -- An unverified account always has its fixed deletion time (FR-ID-016): none can live forever by omission.
    CONSTRAINT account_unverified_scheduled CHECK (email_verified_at IS NOT NULL OR unverified_delete_at IS NOT NULL)
);

-- The two maintenance tasks of subtask 8 (expiry warning, unverified deletion) select through these.
CREATE INDEX account_expiry_warning ON account (unverified_delete_at)
    WHERE email_verified_at IS NULL AND expiry_warned_at IS NULL;
CREATE INDEX account_unverified_deletion ON account (unverified_delete_at)
    WHERE email_verified_at IS NULL;

-- Separate, versioned records (FR-ID-114). A later purpose-specific consent kind replaces the kind check in a new
-- migration, as V2's message-type check is replaced for ACCOUNT_NOTICE.
CREATE TABLE policy_record (
    account_id  bigint      NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    kind        text        NOT NULL,
    version     text        NOT NULL CHECK (version ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$'),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT policy_record_pkey PRIMARY KEY (account_id, kind, version),
    CONSTRAINT policy_record_kind
        CHECK (kind IN ('TERMS_ACCEPTED', 'PRIVACY_NOTICE_ACKNOWLEDGED', 'AGE_ELIGIBILITY_CONFIRMED'))
);

-- No free-text column: an event cannot hold a password, token, address or session identifier (FR-ID-110).
-- Rows outlive their account; the link is removed on deletion (FR-ID-141).
CREATE TABLE security_event (
    id          bigserial   PRIMARY KEY,
    occurred_at timestamptz NOT NULL DEFAULT now(),
    event_type  text        NOT NULL CHECK (event_type ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    account_id  bigint      REFERENCES account (id) ON DELETE SET NULL,
    -- HMAC-SHA256 of the client network (subtask 4); cleared after 7 days (FR-ID-111).
    network_key bytea       CHECK (network_key IS NULL OR length(network_key) = 32)
);

-- Event retention (90 days) selects through this index.
CREATE INDEX security_event_occurred ON security_event (occurred_at);
-- Network-key clearing (7 days) touches only rows that still hold a key.
CREATE INDEX security_event_network_key ON security_event (occurred_at) WHERE network_key IS NOT NULL;
-- Deleting an account sets its events' link to NULL; without this index every deletion scans the event table.
CREATE INDEX security_event_account ON security_event (account_id) WHERE account_id IS NOT NULL;
