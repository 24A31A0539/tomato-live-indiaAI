-- V6: Payments and Webhook Event Audit/Idempotency Schema
--
-- Keeps V1, V2, V3, V4, and V5 untouched (already applied migrations must never be edited).
-- Supports full payment retry history (monotonic attempt_number per order, never erasing
-- FAILED attempts), strict single PENDING / single SUCCEEDED invariants per order,
-- idempotent webhook deduplication via UNIQUE(event_id), and out-of-order protection.

-- =============================================================================
-- 1. Payments (Preserves Full Attempt History)
-- =============================================================================
CREATE TABLE payments (
    id                   UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id             UUID           NOT NULL,
    attempt_number       INT            NOT NULL,
    amount               NUMERIC(12,2)  NOT NULL,
    currency             VARCHAR(3)     NOT NULL DEFAULT 'INR',
    status               VARCHAR(30)    NOT NULL DEFAULT 'PENDING',
    provider             VARCHAR(40)    NOT NULL DEFAULT 'WEBHOOK_MOCK',
    provider_reference   VARCHAR(128),
    last_event_timestamp BIGINT,
    paid_at              TIMESTAMPTZ,
    failed_at            TIMESTAMPTZ,
    created_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT fk_payments_order FOREIGN KEY (order_id)
        REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT uq_payments_order_attempt UNIQUE (order_id, attempt_number),
    CONSTRAINT chk_payments_attempt_positive CHECK (attempt_number >= 1),
    CONSTRAINT chk_payments_amount_non_negative CHECK (amount >= 0),
    CONSTRAINT chk_payments_currency_format CHECK (
        currency = UPPER(BTRIM(currency)) AND LENGTH(currency) = 3
    ),
    CONSTRAINT chk_payments_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT chk_payments_state_timestamps CHECK (
        (status = 'PENDING'   AND paid_at IS NULL     AND failed_at IS NULL)
        OR (status = 'SUCCEEDED' AND paid_at IS NOT NULL AND failed_at IS NULL)
        OR (status = 'FAILED'    AND paid_at IS NULL     AND failed_at IS NOT NULL)
    )
);

-- At most one active PENDING attempt per order (allows new retry rows after FAILED)
CREATE UNIQUE INDEX uq_payments_one_pending_per_order
    ON payments (order_id)
    WHERE status = 'PENDING';

-- At most one SUCCEEDED payment per order
CREATE UNIQUE INDEX uq_payments_one_succeeded_per_order
    ON payments (order_id)
    WHERE status = 'SUCCEEDED';

CREATE INDEX idx_payments_order_created
    ON payments (order_id, attempt_number DESC);

-- =============================================================================
-- 2. Payment Webhook Events (Idempotent Deduplication & Out-of-Order Audit)
-- =============================================================================
CREATE TABLE payment_webhook_events (
    id                  UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id            VARCHAR(128)   NOT NULL,
    event_type          VARCHAR(80)    NOT NULL,
    order_id            UUID,
    payment_id          UUID,
    amount              NUMERIC(12,2),
    signature_timestamp BIGINT         NOT NULL,
    processing_status   VARCHAR(30)    NOT NULL,
    processing_note     VARCHAR(120),
    payload             TEXT           NOT NULL,
    processed_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT fk_webhook_events_order FOREIGN KEY (order_id)
        REFERENCES orders (id) ON DELETE SET NULL,
    CONSTRAINT fk_webhook_events_payment FOREIGN KEY (payment_id)
        REFERENCES payments (id) ON DELETE SET NULL,
    CONSTRAINT uq_payment_webhook_events_event_id UNIQUE (event_id),
    CONSTRAINT chk_webhook_events_event_id_non_blank CHECK (LENGTH(BTRIM(event_id)) > 0),
    CONSTRAINT chk_webhook_events_processing_status CHECK (
        processing_status IN ('PROCESSED', 'IGNORED')
    )
);

CREATE INDEX idx_webhook_events_order_ts
    ON payment_webhook_events (order_id, signature_timestamp DESC)
    WHERE order_id IS NOT NULL AND processing_status = 'PROCESSED';
