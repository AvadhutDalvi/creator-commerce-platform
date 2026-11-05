
-- =====================================================
-- V6: Payment Module
-- Source: docs/database/database-design.md
-- =====================================================

-- 1. PAYMENT OBLIGATIONS
CREATE TABLE payment_obligations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    collaboration_id UUID NOT NULL UNIQUE,

    amount_minor BIGINT NOT NULL
        CHECK (amount_minor > 0),

    currency CHAR(3) NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (
            status IN (
                'PENDING',
                'PAID',
                'CANCELLED'
            )
        ),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    paid_at TIMESTAMPTZ,

    CONSTRAINT fk_payment_obligations_collaboration
        FOREIGN KEY (collaboration_id)
        REFERENCES collaborations(id)
);


-- 2. PAYMENT ATTEMPTS
CREATE TABLE payment_attempts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    payment_obligation_id UUID NOT NULL,

    provider VARCHAR(30) NOT NULL
        CHECK (provider = 'RAZORPAY'),

    provider_order_id VARCHAR(150),
    provider_payment_id VARCHAR(150),

    amount_minor BIGINT NOT NULL
        CHECK (amount_minor > 0),

    currency CHAR(3) NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'CREATED'
        CHECK (
            status IN (
                'CREATED',
                'PENDING',
                'AUTHORIZED',
                'CAPTURED',
                'FAILED'
            )
        ),

    failure_reason TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_payment_attempts_obligation
        FOREIGN KEY (payment_obligation_id)
        REFERENCES payment_obligations(id)
);

-- Provider identifiers must be unique when present.
CREATE UNIQUE INDEX uq_payment_attempts_provider_order
    ON payment_attempts (provider_order_id)
    WHERE provider_order_id IS NOT NULL;

CREATE UNIQUE INDEX uq_payment_attempts_provider_payment
    ON payment_attempts (provider_payment_id)
    WHERE provider_payment_id IS NOT NULL;

-- Only one captured payment attempt per obligation.
CREATE UNIQUE INDEX uq_payment_attempts_captured_obligation
    ON payment_attempts (payment_obligation_id)
    WHERE status = 'CAPTURED';

CREATE INDEX idx_payment_attempts_obligation_created
    ON payment_attempts (payment_obligation_id, created_at DESC);


-- 3. PROVIDER WEBHOOK EVENTS
CREATE TABLE provider_webhook_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider VARCHAR(30) NOT NULL
        CHECK (provider = 'RAZORPAY'),

    provider_event_id VARCHAR(200) NOT NULL,

    payment_attempt_id UUID,

    event_type VARCHAR(120) NOT NULL,

    payload JSONB NOT NULL,

    processing_status VARCHAR(20) NOT NULL DEFAULT 'RECEIVED'
        CHECK (
            processing_status IN (
                'RECEIVED',
                'PROCESSED',
                'FAILED'
            )
        ),

    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMPTZ,

    processing_error TEXT,

    CONSTRAINT fk_provider_webhook_events_payment_attempt
        FOREIGN KEY (payment_attempt_id)
        REFERENCES payment_attempts(id),

    CONSTRAINT uq_provider_webhook_events_provider_event
        UNIQUE (provider, provider_event_id)
);

CREATE INDEX idx_provider_webhook_events_status_received
    ON provider_webhook_events (processing_status, received_at);

CREATE INDEX idx_provider_webhook_events_payment_attempt
    ON provider_webhook_events (payment_attempt_id);
