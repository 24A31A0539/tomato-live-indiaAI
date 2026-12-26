-- V10: Additive Email OTP Support on email_verification_tokens
--
-- Keeps V1 through V9 completely untouched and preserves all existing user accounts and roles.
-- Adds:
--   1. verification_type ('LINK' for legacy rows, 'OTP' for 6-digit email OTPs)
--   2. otp_salt (per-OTP random salt preventing 6-digit hash collisions and offline rainbow tables)
--   3. attempt_count & max_attempts (enforces max 5 incorrect guesses per OTP atomically)
--   4. Revokes any unconsumed legacy LINK tokens so old links cannot bypass the OTP flow.

ALTER TABLE email_verification_tokens
    ADD COLUMN verification_type VARCHAR(16) NOT NULL DEFAULT 'LINK',
    ADD COLUMN otp_salt          VARCHAR(64),
    ADD COLUMN attempt_count     INT         NOT NULL DEFAULT 0,
    ADD COLUMN max_attempts      INT         NOT NULL DEFAULT 5;

ALTER TABLE email_verification_tokens
    ADD CONSTRAINT chk_email_ver_tokens_type
        CHECK (verification_type IN ('LINK', 'OTP')),
    ADD CONSTRAINT chk_email_ver_tokens_salt_for_otp
        CHECK (verification_type <> 'OTP' OR (otp_salt IS NOT NULL AND LENGTH(BTRIM(otp_salt)) >= 16)),
    ADD CONSTRAINT chk_email_ver_tokens_attempts_bounds
        CHECK (attempt_count >= 0 AND max_attempts >= 1 AND attempt_count <= max_attempts);

UPDATE email_verification_tokens
   SET revoked_at = now()
 WHERE verification_type = 'LINK'
   AND consumed_at IS NULL
   AND revoked_at IS NULL;

CREATE INDEX idx_email_ver_tokens_user_otp_latest
    ON email_verification_tokens (user_id, created_at DESC)
    WHERE verification_type = 'OTP';
