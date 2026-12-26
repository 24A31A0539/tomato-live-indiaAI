-- V5: Customer Orders and Order Item Snapshots Schema
--
-- Keeps V1, V2, V3, and V4 untouched (already applied migrations must never be edited).
-- External order lifecycle is strictly: PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED.
-- Payment status and dispatch status are kept strictly separate from external order status.
-- order_items stores immutable item_name and unit_price snapshots with nullable menu_item_id
-- ON DELETE SET NULL so deleting a menu item never corrupts historical orders.

-- =============================================================================
-- 1. Orders
-- =============================================================================
CREATE TABLE orders (
    id                 UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id        UUID           NOT NULL,
    restaurant_id      UUID           NOT NULL,
    rider_id           UUID,
    status             VARCHAR(30)    NOT NULL DEFAULT 'PLACED',
    payment_status     VARCHAR(30)    NOT NULL DEFAULT 'PENDING',
    dispatch_status    VARCHAR(30)    NOT NULL DEFAULT 'IDLE',
    currency           VARCHAR(3)     NOT NULL DEFAULT 'INR',
    total_amount       NUMERIC(12,2)  NOT NULL,
    delivery_address   VARCHAR(500)   NOT NULL,
    delivery_latitude  NUMERIC(9,6),
    delivery_longitude NUMERIC(9,6),
    idempotency_key    VARCHAR(128)   NOT NULL,
    request_hash       CHAR(64)       NOT NULL,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT fk_orders_customer FOREIGN KEY (customer_id)
        REFERENCES customer_profiles (id) ON DELETE RESTRICT,
    CONSTRAINT fk_orders_restaurant FOREIGN KEY (restaurant_id)
        REFERENCES restaurant_profiles (id) ON DELETE RESTRICT,
    CONSTRAINT fk_orders_rider FOREIGN KEY (rider_id)
        REFERENCES rider_profiles (id) ON DELETE SET NULL,
    CONSTRAINT uq_orders_customer_idempotency_key UNIQUE (customer_id, idempotency_key),
    CONSTRAINT chk_orders_status CHECK (
        status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED')
    ),
    CONSTRAINT chk_orders_payment_status CHECK (
        payment_status IN ('PENDING', 'PAID', 'FAILED')
    ),
    CONSTRAINT chk_orders_dispatch_status CHECK (
        dispatch_status IN ('IDLE', 'SEARCHING', 'OFFERED', 'ASSIGNED', 'FAILED')
    ),
    CONSTRAINT chk_orders_currency_format CHECK (
        currency = UPPER(BTRIM(currency)) AND LENGTH(currency) = 3
    ),
    CONSTRAINT chk_orders_total_non_negative CHECK (total_amount >= 0),
    CONSTRAINT chk_orders_delivery_address_non_blank CHECK (LENGTH(BTRIM(delivery_address)) > 0),
    CONSTRAINT chk_orders_delivery_coord_pair CHECK (
        (delivery_latitude IS NULL AND delivery_longitude IS NULL)
        OR (delivery_latitude IS NOT NULL AND delivery_longitude IS NOT NULL)
    ),
    CONSTRAINT chk_orders_delivery_latitude CHECK (
        delivery_latitude IS NULL OR (delivery_latitude BETWEEN -90 AND 90)
    ),
    CONSTRAINT chk_orders_delivery_longitude CHECK (
        delivery_longitude IS NULL OR (delivery_longitude BETWEEN -180 AND 180)
    ),
    CONSTRAINT chk_orders_idempotency_key_non_blank CHECK (LENGTH(BTRIM(idempotency_key)) > 0),
    CONSTRAINT chk_orders_request_hash_length CHECK (LENGTH(BTRIM(request_hash)) = 64)
);

CREATE INDEX idx_orders_customer_created
    ON orders (customer_id, created_at DESC);

CREATE INDEX idx_orders_restaurant_status_created
    ON orders (restaurant_id, status, created_at DESC);

CREATE INDEX idx_orders_rider_status
    ON orders (rider_id, status)
    WHERE rider_id IS NOT NULL;

-- =============================================================================
-- 2. Order Item Snapshots
-- =============================================================================
CREATE TABLE order_items (
    id           UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id     UUID           NOT NULL,
    menu_item_id UUID,
    item_name    VARCHAR(150)   NOT NULL,
    unit_price   NUMERIC(10,2)  NOT NULL,
    quantity     INT            NOT NULL,
    line_total   NUMERIC(12,2)  NOT NULL,
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id)
        REFERENCES orders (id) ON DELETE CASCADE,
    CONSTRAINT fk_order_items_menu_item FOREIGN KEY (menu_item_id)
        REFERENCES menu_items (id) ON DELETE SET NULL,
    CONSTRAINT chk_order_items_name_non_blank CHECK (LENGTH(BTRIM(item_name)) > 0),
    CONSTRAINT chk_order_items_unit_price_non_negative CHECK (unit_price >= 0),
    CONSTRAINT chk_order_items_quantity_range CHECK (quantity BETWEEN 1 AND 100),
    CONSTRAINT chk_order_items_line_total CHECK (line_total = unit_price * quantity)
);

CREATE INDEX idx_order_items_order_id
    ON order_items (order_id);

CREATE INDEX idx_order_items_menu_item_id
    ON order_items (menu_item_id)
    WHERE menu_item_id IS NOT NULL;
