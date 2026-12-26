-- V11: Order Cancellation Support (M2)
--
-- Keeps V1 through V10 untouched (already applied migrations must never be edited).
-- Adds CANCELLED as a terminal state in orders.status, orders.dispatch_status,
-- dispatch_jobs.state, and order_status_history, along with audit columns on orders.

-- =============================================================================
-- 1. Orders: CANCELLED status, dispatch_status, and cancellation audit columns
-- =============================================================================
ALTER TABLE orders
    DROP CONSTRAINT IF EXISTS chk_orders_status,
    DROP CONSTRAINT IF EXISTS chk_orders_dispatch_status;

ALTER TABLE orders
    ADD COLUMN cancelled_at        TIMESTAMPTZ,
    ADD COLUMN cancelled_by        UUID,
    ADD COLUMN cancelled_by_role   VARCHAR(20),
    ADD COLUMN cancellation_reason VARCHAR(500);

ALTER TABLE orders
    ADD CONSTRAINT fk_orders_cancelled_by FOREIGN KEY (cancelled_by)
        REFERENCES users (id) ON DELETE SET NULL,
    ADD CONSTRAINT chk_orders_status CHECK (
        status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')
    ),
    ADD CONSTRAINT chk_orders_dispatch_status CHECK (
        dispatch_status IN ('IDLE', 'SEARCHING', 'OFFERED', 'ASSIGNED', 'FAILED', 'CANCELLED')
    ),
    ADD CONSTRAINT chk_orders_cancellation_fields CHECK (
        (status = 'CANCELLED'
            AND cancelled_at IS NOT NULL
            AND cancelled_by_role IS NOT NULL
            AND cancelled_by_role IN ('CUSTOMER', 'RESTAURANT', 'ADMIN'))
        OR (status <> 'CANCELLED'
            AND cancelled_at IS NULL
            AND cancelled_by IS NULL
            AND cancelled_by_role IS NULL
            AND cancellation_reason IS NULL)
    );

-- =============================================================================
-- 2. Order Status History: allow CANCELLED and CUSTOMER role
-- =============================================================================
ALTER TABLE order_status_history
    DROP CONSTRAINT IF EXISTS chk_order_status_history_from,
    DROP CONSTRAINT IF EXISTS chk_order_status_history_to,
    DROP CONSTRAINT IF EXISTS chk_order_status_history_role;

ALTER TABLE order_status_history
    ADD CONSTRAINT chk_order_status_history_from CHECK (
        from_status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')
    ),
    ADD CONSTRAINT chk_order_status_history_to CHECK (
        to_status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')
    ),
    ADD CONSTRAINT chk_order_status_history_role CHECK (
        changed_by_role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')
    );

-- =============================================================================
-- 3. Dispatch Jobs: allow terminal CANCELLED state
-- =============================================================================
ALTER TABLE dispatch_jobs
    DROP CONSTRAINT IF EXISTS chk_dispatch_jobs_state;

ALTER TABLE dispatch_jobs
    ADD CONSTRAINT chk_dispatch_jobs_state CHECK (
        state IN ('SEARCHING', 'OFFERED', 'ASSIGNED', 'PAUSED', 'CANCELLED')
    );
