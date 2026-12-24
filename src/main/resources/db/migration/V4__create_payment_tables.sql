-- ERD 4.14, 4.15, 4.18 / PAY-01~02 / ADR-09, ADR-11.
-- Provider-specific contracts, transaction coordination, validation across orders and
-- payments, and external calls belong to service implementation.
CREATE TABLE payments (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES orders(id),
    provider VARCHAR(40) NOT NULL,
    environment VARCHAR(12) NOT NULL,
    status VARCHAR(25) NOT NULL,
    expected_amount BIGINT NOT NULL,
    approved_amount BIGINT,
    canceled_amount BIGINT NOT NULL DEFAULT 0,
    approved_provider_payment_id VARCHAR(255),
    approved_at TIMESTAMPTZ,
    canceled_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_payments_order UNIQUE (order_id),
    CONSTRAINT ck_payments_environment CHECK (environment IN ('TEST', 'SIMULATED')),
    CONSTRAINT ck_payments_status CHECK (status IN ('READY', 'APPROVING', 'APPROVED', 'FAILED', 'UNKNOWN', 'CANCEL_PENDING', 'CANCELED', 'CANCEL_FAILED')),
    CONSTRAINT ck_payments_expected_amount CHECK (expected_amount BETWEEN 1 AND 1000000),
    CONSTRAINT ck_payments_approved_amount CHECK (approved_amount IS NULL OR approved_amount = expected_amount),
    CONSTRAINT ck_payments_canceled_amount CHECK (canceled_amount >= 0 AND canceled_amount <= COALESCE(approved_amount, 0)),
    CONSTRAINT ck_payments_approval_fields CHECK (
        (approved_amount IS NULL AND approved_provider_payment_id IS NULL AND approved_at IS NULL)
        OR (approved_amount IS NOT NULL AND approved_provider_payment_id IS NOT NULL
            AND btrim(approved_provider_payment_id) <> '' AND approved_at IS NOT NULL)
    ),
    CONSTRAINT ck_payments_approved_status CHECK (
        (status IN ('APPROVED', 'CANCEL_PENDING', 'CANCELED', 'CANCEL_FAILED')) = (approved_amount IS NOT NULL)
    ),
    CONSTRAINT ck_payments_canceled_status CHECK (
        (status = 'CANCELED' AND approved_amount IS NOT NULL AND canceled_amount = approved_amount AND canceled_at IS NOT NULL)
        OR (status <> 'CANCELED' AND canceled_at IS NULL)
    ),
    CONSTRAINT ck_payments_version CHECK (version >= 0)
);
CREATE UNIQUE INDEX uq_payments_approved_reference ON payments (environment, provider, approved_provider_payment_id)
    WHERE approved_provider_payment_id IS NOT NULL;
CREATE INDEX ix_payments_status_updated_id ON payments (status, updated_at, id);

CREATE TABLE idempotency_requests (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id BIGINT NOT NULL REFERENCES users(id),
    operation VARCHAR(32) NOT NULL,
    client_key UUID NOT NULL,
    request_hash BYTEA NOT NULL,
    order_id BIGINT REFERENCES orders(id),
    state VARCHAR(16) NOT NULL,
    outcome_code VARCHAR(80),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_idempotency_actor_operation_key UNIQUE (actor_id, operation, client_key),
    CONSTRAINT ck_idempotency_operation CHECK (operation IN ('ORDER_CREATE', 'PAYMENT_START', 'PAYMENT_CONFIRM', 'ORDER_CANCEL', 'OWNER_REJECT', 'PAYMENT_RECONCILE')),
    CONSTRAINT ck_idempotency_state CHECK (state IN ('IN_PROGRESS', 'COMPLETED')),
    CONSTRAINT ck_idempotency_hash CHECK (octet_length(request_hash) > 0)
);
CREATE INDEX ix_idempotency_order ON idempotency_requests (order_id);

CREATE TABLE payment_attempts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id BIGINT NOT NULL REFERENCES payments(id),
    operation VARCHAR(15) NOT NULL,
    request_id UUID NOT NULL,
    idempotency_request_id BIGINT REFERENCES idempotency_requests(id),
    provider_idempotency_key VARCHAR(255),
    provider_transaction_ref VARCHAR(255),
    requested_amount BIGINT,
    result VARCHAR(20) NOT NULL,
    confirmed_provider_state VARCHAR(40),
    confirmed_amount BIGINT,
    error_code VARCHAR(80),
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    parent_attempt_id BIGINT,
    CONSTRAINT uq_payment_attempts_request UNIQUE (request_id),
    CONSTRAINT uq_payment_attempts_id_payment UNIQUE (id, payment_id),
    CONSTRAINT fk_payment_attempts_parent_payment FOREIGN KEY (parent_attempt_id, payment_id)
        REFERENCES payment_attempts(id, payment_id),
    CONSTRAINT ck_payment_attempts_not_self_parent CHECK (parent_attempt_id IS NULL OR parent_attempt_id <> id),
    CONSTRAINT ck_payment_attempts_operation CHECK (operation IN ('APPROVE', 'QUERY', 'CANCEL')),
    CONSTRAINT ck_payment_attempts_result CHECK (result IN ('STARTED', 'SUCCEEDED', 'FAILED', 'UNKNOWN')),
    CONSTRAINT ck_payment_attempts_requested_amount CHECK (requested_amount IS NULL OR requested_amount >= 0),
    CONSTRAINT ck_payment_attempts_confirmed_amount CHECK (confirmed_amount IS NULL OR confirmed_amount >= 0)
);
-- Reserve one unresolved mutation per payment; read-only reconciliation must remain possible.
CREATE UNIQUE INDEX uq_payment_attempts_one_unresolved_mutation ON payment_attempts (payment_id)
    WHERE operation IN ('APPROVE', 'CANCEL') AND result IN ('STARTED', 'UNKNOWN');
CREATE INDEX ix_payment_attempts_payment_operation_started_id ON payment_attempts (payment_id, operation, started_at DESC, id);
CREATE INDEX ix_payment_attempts_result_started ON payment_attempts (result, started_at);
CREATE INDEX ix_payment_attempts_idempotency ON payment_attempts (idempotency_request_id);
