-- ERD 4.1-4.3 / AUTH-01~03 / ADR-08, ADR-11.
-- No seed accounts, credentials, destructive operations, or external calls.
CREATE TABLE users (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email VARCHAR(254) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    nickname VARCHAR(30) NOT NULL,
    role VARCHAR(20) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deactivated_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT ck_users_email_normalized CHECK (email = lower(btrim(email)) AND email !~ '^[[:space:]]|[[:space:]]$' AND char_length(email) > 0),
    CONSTRAINT ck_users_password_hash_nonempty CHECK (char_length(password_hash) > 0),
    CONSTRAINT ck_users_nickname_length CHECK (char_length(nickname) BETWEEN 2 AND 30),
    CONSTRAINT ck_users_role CHECK (role IN ('CUSTOMER', 'OWNER', 'ADMIN')),
    CONSTRAINT ck_users_version CHECK (version >= 0)
);
CREATE INDEX ix_users_role_active_id ON users (role, is_active, id);

CREATE TABLE refresh_sessions (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    last_used_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    revoke_reason VARCHAR(40),
    -- Absolute lifetime: at most 168 hours from created_at; service must never change created_at/expires_at on rotation.
    CONSTRAINT ck_refresh_sessions_lifetime CHECK (
        expires_at > created_at AND expires_at <= created_at + INTERVAL '168 hours'
    ),
    CONSTRAINT ck_refresh_sessions_last_used CHECK (
        last_used_at IS NULL OR (last_used_at >= created_at AND last_used_at < expires_at)
    ),
    CONSTRAINT ck_refresh_sessions_revoked_at CHECK (revoked_at IS NULL OR revoked_at >= created_at),
    CONSTRAINT ck_refresh_sessions_revoke_reason CHECK (revoke_reason IS NULL OR revoked_at IS NOT NULL)
);
CREATE INDEX ix_refresh_sessions_user_revoked ON refresh_sessions (user_id, revoked_at);
CREATE INDEX ix_refresh_sessions_expires_at ON refresh_sessions (expires_at);

CREATE TABLE refresh_tokens (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES refresh_sessions(id),
    token_hash BYTEA NOT NULL,
    previous_token_id BIGINT,
    issued_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash),
    CONSTRAINT uq_refresh_tokens_previous UNIQUE (previous_token_id),
    CONSTRAINT uq_refresh_tokens_id_session UNIQUE (id, session_id),
    CONSTRAINT fk_refresh_tokens_previous_session FOREIGN KEY (previous_token_id, session_id)
        REFERENCES refresh_tokens(id, session_id),
    CONSTRAINT ck_refresh_tokens_not_self CHECK (previous_token_id IS NULL OR previous_token_id <> id),
    CONSTRAINT ck_refresh_tokens_hash_nonempty CHECK (octet_length(token_hash) > 0),
    CONSTRAINT ck_refresh_tokens_lifetime CHECK (expires_at > issued_at),
    CONSTRAINT ck_refresh_tokens_consumed_at CHECK (
        consumed_at IS NULL OR (consumed_at >= issued_at AND consumed_at < expires_at)
    ),
    CONSTRAINT ck_refresh_tokens_revoked_at CHECK (revoked_at IS NULL OR revoked_at >= issued_at)
);
CREATE INDEX ix_refresh_tokens_session_issued ON refresh_tokens (session_id, issued_at DESC);
-- One not-yet-consumed/not-yet-revoked token per session; no clock-dependent index predicate.
CREATE UNIQUE INDEX uq_refresh_tokens_one_current ON refresh_tokens (session_id)
    WHERE consumed_at IS NULL AND revoked_at IS NULL;
