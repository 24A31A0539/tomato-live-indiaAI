-- V8: Asynchronous Dispatch, Durable Retry State, Transactional Outbox, and Parallel Offers
--
-- Keeps V1 through V7 untouched (already applied migrations must never be edited).
-- 1. Adds idx_orders_ready_unassigned on orders for fast unassigned READY scans.
-- 2. Adds dispatch_jobs with monotonic `generation` fencing token and durable retry state.
-- 3. Adds outbox_events with `event_generation` so a new dispatch trigger can never be lost
--    during the XADD-to-PUBLISHED timing window.
-- 4. Adds delivery_offers supporting configurable parallel batches (multiple PENDING offers
--    per order, strictly one ACCEPTED offer per order, no duplicate (order_id, rider_id)).

-- =============================================================================
-- 1. Additive index on existing orders table
-- =============================================================================
CREATE INDEX idx_orders_ready_unassigned
    ON orders (status, dispatch_status, updated_at)
    WHERE status = 'READY' AND rider_id IS NULL;

-- =============================================================================
-- 2. Durable Per-Order Dispatch Jobs (Retry, Backoff, Generation Fencing)
-- =============================================================================
CREATE TABLE dispatch_jobs (
    id              UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id        UUID          NOT NULL,
    state           VARCHAR(30)   NOT NULL DEFAULT 'SEARCHING',
    generation      BIGINT        NOT NULL DEFAULT 1,
    retry_count     INT           NOT NULL DEFAULT 0,
    offer_round     INT           NOT NULL DEFAULT 0,
    next_retry_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    needs_attention BOOLEAN       NOT NULL DEFAULT false,
    last_error      VARCHAR(500),
    first_ready_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    assigned_at     TIMESTAMPTZ,
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT fk_dispatch_jobs_order FOREIGN KEY (order_id)
        REFERENCES orders (id) ON DELETE CASCADE,
    CONSTRAINT uq_dispatch_jobs_order UNIQUE (order_id),
    CONSTRAINT chk_dispatch_jobs_state CHECK (
        state IN ('SEARCHING', 'OFFERED', 'ASSIGNED', 'PAUSED')
    ),
    CONSTRAINT chk_dispatch_jobs_generation CHECK (generation >= 1),
    CONSTRAINT chk_dispatch_jobs_retry_count CHECK (retry_count >= 0),
    CONSTRAINT chk_dispatch_jobs_offer_round CHECK (offer_round >= 0),
    CONSTRAINT chk_dispatch_jobs_assigned_at CHECK (
        (state = 'ASSIGNED' AND assigned_at IS NOT NULL)
        OR (state <> 'ASSIGNED' AND assigned_at IS NULL)
    )
);

CREATE INDEX idx_dispatch_jobs_retry_due
    ON dispatch_jobs (state, next_retry_at)
    WHERE state = 'SEARCHING';

CREATE INDEX idx_dispatch_jobs_attention
    ON dispatch_jobs (needs_attention, updated_at)
    WHERE needs_attention = true;

-- =============================================================================
-- 3. Transactional Outbox (Reliable Event Publication to Redis Streams)
-- =============================================================================
CREATE TABLE outbox_events (
    id               UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type       VARCHAR(60)   NOT NULL,
    aggregate_type   VARCHAR(40)   NOT NULL,
    aggregate_id     UUID          NOT NULL,
    event_generation BIGINT        NOT NULL DEFAULT 1,
    payload          TEXT          NOT NULL,
    status           VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    publish_attempts INT           NOT NULL DEFAULT 0,
    available_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    published_at     TIMESTAMPTZ,
    last_error       VARCHAR(500),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT chk_outbox_status CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
    CONSTRAINT chk_outbox_event_generation CHECK (event_generation >= 1),
    CONSTRAINT chk_outbox_publish_attempts CHECK (publish_attempts >= 0)
);

-- Prevents duplicate events for the same generation while allowing generation N+1
-- to be inserted even while generation N is still PENDING during the XADD window.
CREATE UNIQUE INDEX uq_outbox_aggregate_event_generation
    ON outbox_events (aggregate_id, event_type, event_generation);

CREATE INDEX idx_outbox_pending_due
    ON outbox_events (status, available_at, created_at)
    WHERE status = 'PENDING';

-- =============================================================================
-- 4. Delivery Offers (Parallel Batch Supported; Strictly 1 ACCEPTED per Order)
-- =============================================================================
CREATE TABLE delivery_offers (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id        UUID         NOT NULL,
    rider_id        UUID         NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempt_number  INT          NOT NULL DEFAULT 1,
    distance_meters INT,
    expires_at      TIMESTAMPTZ  NOT NULL,
    responded_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT fk_delivery_offers_order FOREIGN KEY (order_id)
        REFERENCES orders (id) ON DELETE CASCADE,
    CONSTRAINT fk_delivery_offers_rider FOREIGN KEY (rider_id)
        REFERENCES rider_profiles (id) ON DELETE RESTRICT,
    CONSTRAINT uq_delivery_offers_order_rider UNIQUE (order_id, rider_id),
    CONSTRAINT chk_delivery_offers_status CHECK (
        status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'EXPIRED', 'CANCELLED')
    ),
    CONSTRAINT chk_delivery_offers_attempt CHECK (attempt_number >= 1),
    CONSTRAINT chk_delivery_offers_responded_at CHECK (
        (status = 'PENDING' AND responded_at IS NULL)
        OR (status <> 'PENDING' AND responded_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_delivery_offers_one_accepted_per_order
    ON delivery_offers (order_id)
    WHERE status = 'ACCEPTED';

CREATE INDEX idx_delivery_offers_pending_expiry
    ON delivery_offers (status, expires_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_delivery_offers_rider_pending
    ON delivery_offers (rider_id, status, expires_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_delivery_offers_order_pending
    ON delivery_offers (order_id)
    WHERE status = 'PENDING';
