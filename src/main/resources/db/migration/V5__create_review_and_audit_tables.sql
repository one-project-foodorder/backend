-- ERD 4.16, 4.17 / REV-01~02, ADM-01 / ADR-07, ADR-10, ADR-11.
-- Order ownership/completion, admin authorization, allowed transitions, audit payload
-- allowlists and atomic audit writes require service implementation.
CREATE TABLE reviews (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES orders(id),
    rating SMALLINT NOT NULL,
    content VARCHAR(1000),
    is_hidden BOOLEAN NOT NULL DEFAULT FALSE,
    hidden_at TIMESTAMPTZ,
    hidden_by BIGINT REFERENCES users(id),
    hidden_reason VARCHAR(500),
    deleted_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_reviews_order UNIQUE (order_id),
    CONSTRAINT ck_reviews_rating CHECK (rating BETWEEN 1 AND 5),
    CONSTRAINT ck_reviews_version CHECK (version >= 0),
    CONSTRAINT ck_reviews_hidden_fields CHECK (
        (is_hidden AND hidden_at IS NOT NULL AND hidden_by IS NOT NULL
            AND hidden_reason IS NOT NULL AND char_length(btrim(hidden_reason)) > 0)
        OR (NOT is_hidden AND hidden_at IS NULL AND hidden_by IS NULL AND hidden_reason IS NULL)
    )
);
-- Do not delete review rows: the retained unique order reference prevents recreation.
-- Public queries must exclude hidden/deleted reviews and non-public restaurants.
-- Add public-query indexes only after measuring the join and aggregate workload.

CREATE TABLE management_audit_logs (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id BIGINT NOT NULL REFERENCES users(id),
    action VARCHAR(50) NOT NULL,
    target_type VARCHAR(30) NOT NULL,
    target_id BIGINT NOT NULL,
    before_value JSONB,
    after_value JSONB,
    reason_code VARCHAR(40),
    reason_text VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_audit_action CHECK (char_length(btrim(action)) > 0),
    CONSTRAINT ck_audit_target_type CHECK (char_length(btrim(target_type)) > 0),
    CONSTRAINT ck_audit_target_id CHECK (target_id > 0),
    CONSTRAINT ck_audit_reason_text CHECK (reason_text IS NULL OR char_length(btrim(reason_text)) > 0),
    CONSTRAINT ck_audit_before_object CHECK (before_value IS NULL OR jsonb_typeof(before_value) = 'object'),
    CONSTRAINT ck_audit_after_object CHECK (after_value IS NULL OR jsonb_typeof(after_value) = 'object')
);
CREATE INDEX ix_audit_target_created ON management_audit_logs (target_type, target_id, created_at DESC);
CREATE INDEX ix_audit_actor_created ON management_audit_logs (actor_id, created_at DESC);
