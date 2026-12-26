-- V2: Tomato Live Identity, Multi-Role, Profile, and Partner Application Schema
--
-- Approved design notes:
--   1. One central `users` row per person with normalized lowercase, trimmed email.
--   2. Multiple roles per user via `user_roles` (CUSTOMER, RESTAURANT, RIDER, ADMIN).
--      Pending partner applicants do NOT receive RESTAURANT/RIDER role rows until approved.
--   3. Separate `customer_profiles`, `restaurant_profiles` (1 per owner for MVP),
--      and `rider_profiles` (including GPS, online status, and capacity fields).
--   4. Email verification (`email_verified`, `email_verified_at`, `users.status`) is kept
--      strictly separate from admin approval (`restaurant_applications`, `rider_applications`).
--   5. Admin accounts are never created by public registration or hardcoded in migrations.
--      Environment-based bootstrap will be implemented in the backend startup layer (Step 2B).

-- =============================================================================
-- 1. Central Users Table
-- =============================================================================
CREATE TABLE users (
    id                UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    email             VARCHAR(255)  NOT NULL,
    password_hash     VARCHAR(255)  NOT NULL,
    full_name         VARCHAR(150)  NOT NULL,
    phone             VARCHAR(30),
    status            VARCHAR(30)   NOT NULL DEFAULT 'PENDING_VERIFICATION',
    email_verified    BOOLEAN       NOT NULL DEFAULT false,
    email_verified_at TIMESTAMPTZ,
    last_login_at     TIMESTAMPTZ,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT chk_users_email_normalized CHECK (email = LOWER(BTRIM(email))),
    CONSTRAINT chk_users_email_format CHECK (LENGTH(BTRIM(email)) > 3 AND POSITION('@' IN email) > 1),
    CONSTRAINT chk_users_password_hash_non_blank CHECK (LENGTH(BTRIM(password_hash)) > 0),
    CONSTRAINT chk_users_full_name_non_blank CHECK (LENGTH(BTRIM(full_name)) > 0),
    CONSTRAINT chk_users_status CHECK (status IN ('PENDING_VERIFICATION', 'ACTIVE', 'SUSPENDED')),
    CONSTRAINT chk_users_email_verification_consistency CHECK (
        (email_verified = false AND email_verified_at IS NULL)
        OR (email_verified = true AND email_verified_at IS NOT NULL)
    )
);

CREATE INDEX idx_users_status ON users (status);

-- =============================================================================
-- 2. User Roles (Granted Roles Only — Supports Multi-Role Accounts)
-- =============================================================================
CREATE TABLE user_roles (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID         NOT NULL,
    role        VARCHAR(20)  NOT NULL,
    is_active   BOOLEAN      NOT NULL DEFAULT true,
    granted_by  UUID,
    granted_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    revoked_at  TIMESTAMPTZ,

    CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_user_roles_granted_by FOREIGN KEY (granted_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT uq_user_roles_user_role UNIQUE (user_id, role),
    CONSTRAINT chk_user_roles_role CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    CONSTRAINT chk_user_roles_active_revoked_consistency CHECK (
        (is_active = true AND revoked_at IS NULL)
        OR (is_active = false AND revoked_at IS NOT NULL)
    )
);

CREATE INDEX idx_user_roles_user_active ON user_roles (user_id) WHERE is_active = true;
CREATE INDEX idx_user_roles_role_active ON user_roles (role) WHERE is_active = true;

-- =============================================================================
-- 3. Role-Specific Profile Tables
-- =============================================================================

-- 3a. Customer Profile (1:1 with users)
CREATE TABLE customer_profiles (
    id                UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           UUID          NOT NULL,
    default_address   VARCHAR(500),
    default_latitude  NUMERIC(9,6),
    default_longitude NUMERIC(9,6),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT fk_customer_profiles_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT uq_customer_profiles_user UNIQUE (user_id),
    CONSTRAINT chk_customer_profiles_coord_pair CHECK (
        (default_latitude IS NULL AND default_longitude IS NULL)
        OR (default_latitude IS NOT NULL AND default_longitude IS NOT NULL)
    ),
    CONSTRAINT chk_customer_profiles_latitude CHECK (
        default_latitude IS NULL OR (default_latitude BETWEEN -90 AND 90)
    ),
    CONSTRAINT chk_customer_profiles_longitude CHECK (
        default_longitude IS NULL OR (default_longitude BETWEEN -180 AND 180)
    )
);

-- 3b. Restaurant Profile (1:1 with users for MVP)
CREATE TABLE restaurant_profiles (
    id              UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID          NOT NULL,
    restaurant_name VARCHAR(150)  NOT NULL,
    description     VARCHAR(500),
    contact_phone   VARCHAR(30),
    address_line    VARCHAR(500)  NOT NULL,
    latitude        NUMERIC(9,6)  NOT NULL,
    longitude       NUMERIC(9,6)  NOT NULL,
    is_open         BOOLEAN       NOT NULL DEFAULT true,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT fk_restaurant_profiles_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT uq_restaurant_profiles_user UNIQUE (user_id),
    CONSTRAINT chk_restaurant_profiles_name_non_blank CHECK (LENGTH(BTRIM(restaurant_name)) > 0),
    CONSTRAINT chk_restaurant_profiles_address_non_blank CHECK (LENGTH(BTRIM(address_line)) > 0),
    CONSTRAINT chk_restaurant_profiles_latitude CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT chk_restaurant_profiles_longitude CHECK (longitude BETWEEN -180 AND 180)
);

CREATE INDEX idx_restaurant_profiles_open ON restaurant_profiles (is_open) WHERE is_open = true;

-- 3c. Rider Profile (1:1 with users; includes GPS, online state, and capacity authority)
CREATE TABLE rider_profiles (
    id                UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           UUID          NOT NULL,
    vehicle_type      VARCHAR(30)   NOT NULL DEFAULT 'BIKE',
    vehicle_number    VARCHAR(40),
    license_number    VARCHAR(60),
    is_online         BOOLEAN       NOT NULL DEFAULT false,
    last_location_at  TIMESTAMPTZ,
    last_latitude     NUMERIC(9,6),
    last_longitude    NUMERIC(9,6),
    max_capacity      INT           NOT NULL DEFAULT 1,
    reserved_capacity INT           NOT NULL DEFAULT 0,
    active_capacity   INT           NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT fk_rider_profiles_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT uq_rider_profiles_user UNIQUE (user_id),
    CONSTRAINT chk_rider_profiles_vehicle_type CHECK (
        vehicle_type IN ('BICYCLE', 'BIKE', 'SCOOTER', 'CAR')
    ),
    CONSTRAINT chk_rider_profiles_coord_pair CHECK (
        (last_latitude IS NULL AND last_longitude IS NULL)
        OR (last_latitude IS NOT NULL AND last_longitude IS NOT NULL)
    ),
    CONSTRAINT chk_rider_profiles_latitude CHECK (
        last_latitude IS NULL OR (last_latitude BETWEEN -90 AND 90)
    ),
    CONSTRAINT chk_rider_profiles_longitude CHECK (
        last_longitude IS NULL OR (last_longitude BETWEEN -180 AND 180)
    ),
    CONSTRAINT chk_rider_profiles_max_capacity CHECK (max_capacity >= 1),
    CONSTRAINT chk_rider_profiles_reserved_capacity CHECK (reserved_capacity >= 0),
    CONSTRAINT chk_rider_profiles_active_capacity CHECK (active_capacity >= 0),
    CONSTRAINT chk_rider_profiles_capacity_limit CHECK (
        active_capacity + reserved_capacity <= max_capacity
    )
);

CREATE INDEX idx_rider_profiles_online_loc
    ON rider_profiles (is_online, last_location_at)
    WHERE is_online = true;

-- =============================================================================
-- 4. Partner Verification Applications (Separate from Email Verification)
-- =============================================================================

-- 4a. Restaurant Applications
CREATE TABLE restaurant_applications (
    id                   UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id              UUID          NOT NULL,
    restaurant_name      VARCHAR(150)  NOT NULL,
    business_license_ref VARCHAR(100),
    contact_phone        VARCHAR(30),
    address_line         VARCHAR(500)  NOT NULL,
    latitude             NUMERIC(9,6)  NOT NULL,
    longitude            NUMERIC(9,6)  NOT NULL,
    status               VARCHAR(30)   NOT NULL DEFAULT 'PENDING_APPROVAL',
    rejection_reason     VARCHAR(500),
    reviewed_by          UUID,
    reviewed_at          TIMESTAMPTZ,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT fk_restaurant_apps_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_restaurant_apps_reviewed_by FOREIGN KEY (reviewed_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_restaurant_apps_name_non_blank CHECK (LENGTH(BTRIM(restaurant_name)) > 0),
    CONSTRAINT chk_restaurant_apps_address_non_blank CHECK (LENGTH(BTRIM(address_line)) > 0),
    CONSTRAINT chk_restaurant_apps_latitude CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT chk_restaurant_apps_longitude CHECK (longitude BETWEEN -180 AND 180),
    CONSTRAINT chk_restaurant_apps_status CHECK (
        status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')
    ),
    CONSTRAINT chk_restaurant_apps_review_consistency CHECK (
        (status = 'PENDING_APPROVAL' AND reviewed_at IS NULL AND reviewed_by IS NULL AND rejection_reason IS NULL)
        OR (status = 'APPROVED' AND reviewed_at IS NOT NULL AND rejection_reason IS NULL)
        OR (status = 'REJECTED' AND reviewed_at IS NOT NULL AND rejection_reason IS NOT NULL AND LENGTH(BTRIM(rejection_reason)) > 0)
    )
);

-- At most one active pending application per user; allows re-applying after rejection
CREATE UNIQUE INDEX uq_restaurant_apps_one_pending
    ON restaurant_applications (user_id)
    WHERE status = 'PENDING_APPROVAL';

CREATE INDEX idx_restaurant_apps_status_created
    ON restaurant_applications (status, created_at);
CREATE INDEX idx_restaurant_apps_user_id
    ON restaurant_applications (user_id);

-- 4b. Rider Applications
CREATE TABLE rider_applications (
    id               UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id          UUID          NOT NULL,
    vehicle_type     VARCHAR(30)   NOT NULL,
    vehicle_number   VARCHAR(40),
    license_number   VARCHAR(60),
    status           VARCHAR(30)   NOT NULL DEFAULT 'PENDING_APPROVAL',
    rejection_reason VARCHAR(500),
    reviewed_by      UUID,
    reviewed_at      TIMESTAMPTZ,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT fk_rider_apps_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_rider_apps_reviewed_by FOREIGN KEY (reviewed_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_rider_apps_vehicle_type CHECK (
        vehicle_type IN ('BICYCLE', 'BIKE', 'SCOOTER', 'CAR')
    ),
    CONSTRAINT chk_rider_apps_status CHECK (
        status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')
    ),
    CONSTRAINT chk_rider_apps_review_consistency CHECK (
        (status = 'PENDING_APPROVAL' AND reviewed_at IS NULL AND reviewed_by IS NULL AND rejection_reason IS NULL)
        OR (status = 'APPROVED' AND reviewed_at IS NOT NULL AND rejection_reason IS NULL)
        OR (status = 'REJECTED' AND reviewed_at IS NOT NULL AND rejection_reason IS NOT NULL AND LENGTH(BTRIM(rejection_reason)) > 0)
    )
);

-- At most one active pending application per user; allows re-applying after rejection
CREATE UNIQUE INDEX uq_rider_apps_one_pending
    ON rider_applications (user_id)
    WHERE status = 'PENDING_APPROVAL';

CREATE INDEX idx_rider_apps_status_created
    ON rider_applications (status, created_at);
CREATE INDEX idx_rider_apps_user_id
    ON rider_applications (user_id);
