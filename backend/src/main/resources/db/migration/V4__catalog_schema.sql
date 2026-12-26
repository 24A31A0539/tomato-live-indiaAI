-- V4: Restaurant and Food Catalog Schema
--
-- Keeps V1, V2, and V3 untouched (already applied migrations must never be edited).
-- 1. Adds optional `description` to `restaurant_applications` so it matches `restaurant_profiles`.
-- 2. Creates `menu_items` with exact decimal pricing (NUMERIC(10,2)), currency check,
--    case-insensitive unique dish names per restaurant, and browsing indexes.

-- =============================================================================
-- 1. Align restaurant_applications with restaurant_profiles
-- =============================================================================
ALTER TABLE restaurant_applications
    ADD COLUMN description VARCHAR(500);

-- =============================================================================
-- 2. Menu Items
-- =============================================================================
CREATE TABLE menu_items (
    id            UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    restaurant_id UUID           NOT NULL,
    name          VARCHAR(150)   NOT NULL,
    description   VARCHAR(500),
    category      VARCHAR(80),
    price         NUMERIC(10,2)  NOT NULL,
    currency      VARCHAR(3)     NOT NULL DEFAULT 'INR',
    image_url     VARCHAR(500),
    is_veg        BOOLEAN        NOT NULL DEFAULT false,
    is_available  BOOLEAN        NOT NULL DEFAULT true,
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT fk_menu_items_restaurant FOREIGN KEY (restaurant_id)
        REFERENCES restaurant_profiles (id) ON DELETE CASCADE,
    CONSTRAINT chk_menu_items_name_non_blank CHECK (LENGTH(BTRIM(name)) > 0),
    CONSTRAINT chk_menu_items_price_non_negative CHECK (price >= 0),
    CONSTRAINT chk_menu_items_currency_format CHECK (
        currency = UPPER(BTRIM(currency)) AND LENGTH(currency) = 3
    )
);

-- Prevent duplicate dish names within the same restaurant regardless of case/spacing
CREATE UNIQUE INDEX uq_menu_items_restaurant_name_lower
    ON menu_items (restaurant_id, LOWER(BTRIM(name)));

CREATE INDEX idx_menu_items_restaurant_available
    ON menu_items (restaurant_id, is_available);

CREATE INDEX idx_menu_items_category
    ON menu_items (restaurant_id, category)
    WHERE category IS NOT NULL;
