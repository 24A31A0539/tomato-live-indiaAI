-- V3: Require reviewed_by when partner applications are APPROVED
--
-- Keeps V1 and V2 untouched (already applied migrations must never be edited).
-- Also switches reviewed_by foreign keys from ON DELETE SET NULL to ON DELETE RESTRICT
-- so deleting an admin account can never break the APPROVED -> reviewed_by IS NOT NULL
-- invariant. Admin accounts should be suspended (users.status = 'SUSPENDED') instead.

-- =============================================================================
-- 1. restaurant_applications
-- =============================================================================
ALTER TABLE restaurant_applications
    DROP CONSTRAINT fk_restaurant_apps_reviewed_by,
    DROP CONSTRAINT chk_restaurant_apps_review_consistency;

ALTER TABLE restaurant_applications
    ADD CONSTRAINT fk_restaurant_apps_reviewed_by
        FOREIGN KEY (reviewed_by) REFERENCES users (id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_restaurant_apps_review_consistency CHECK (
        (status = 'PENDING_APPROVAL' AND reviewed_at IS NULL AND reviewed_by IS NULL AND rejection_reason IS NULL)
        OR (status = 'APPROVED' AND reviewed_at IS NOT NULL AND reviewed_by IS NOT NULL AND rejection_reason IS NULL)
        OR (status = 'REJECTED' AND reviewed_at IS NOT NULL AND rejection_reason IS NOT NULL AND LENGTH(BTRIM(rejection_reason)) > 0)
    );

-- =============================================================================
-- 2. rider_applications
-- =============================================================================
ALTER TABLE rider_applications
    DROP CONSTRAINT fk_rider_apps_reviewed_by,
    DROP CONSTRAINT chk_rider_apps_review_consistency;

ALTER TABLE rider_applications
    ADD CONSTRAINT fk_rider_apps_reviewed_by
        FOREIGN KEY (reviewed_by) REFERENCES users (id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_rider_apps_review_consistency CHECK (
        (status = 'PENDING_APPROVAL' AND reviewed_at IS NULL AND reviewed_by IS NULL AND rejection_reason IS NULL)
        OR (status = 'APPROVED' AND reviewed_at IS NOT NULL AND reviewed_by IS NOT NULL AND rejection_reason IS NULL)
        OR (status = 'REJECTED' AND reviewed_at IS NOT NULL AND rejection_reason IS NOT NULL AND LENGTH(BTRIM(rejection_reason)) > 0)
    );
