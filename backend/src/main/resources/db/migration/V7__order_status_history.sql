-- V7: Immutable Order Status Audit History
--
-- Keeps V1 through V6 untouched (already applied migrations must never be edited).
-- Records every valid external order status transition atomically in the same
-- transaction as updating orders.status.
-- Strictly preserves the official 5-state lifecycle:
--   PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED

CREATE TABLE order_status_history (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id        UUID         NOT NULL,
    from_status     VARCHAR(30)  NOT NULL,
    to_status       VARCHAR(30)  NOT NULL,
    changed_by      UUID,
    changed_by_role VARCHAR(20)  NOT NULL,
    changed_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT fk_order_status_history_order FOREIGN KEY (order_id)
        REFERENCES orders (id) ON DELETE CASCADE,
    CONSTRAINT fk_order_status_history_user FOREIGN KEY (changed_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_order_status_history_from CHECK (
        from_status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED')
    ),
    CONSTRAINT chk_order_status_history_to CHECK (
        to_status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED')
    ),
    CONSTRAINT chk_order_status_history_role CHECK (
        changed_by_role IN ('RESTAURANT', 'RIDER', 'ADMIN')
    ),
    CONSTRAINT chk_order_status_history_distinct CHECK (from_status <> to_status)
);

CREATE INDEX idx_order_status_history_order_time
    ON order_status_history (order_id, changed_at ASC);
