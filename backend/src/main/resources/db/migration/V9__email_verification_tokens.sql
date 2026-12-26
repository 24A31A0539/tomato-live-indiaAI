-- V9: Email Verification Tokens Schema
--
-- Keeps V1 through V8 completely untouched (already applied migrations must never be edited).
-- Stores ONLY SHA-256 hex hashes of cryptographically secure single-use verification tokens.
-- Plaintext tokens are never persisted, logged, or returned in API responses.

CREATE TABLE email_verification_tokens (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID         NOT NULL,
    token_hash  CHAR(64)     NOT NULL,
    expires_at  TIMESTAMPTZ  NOT NULL,
    consumed_at TIMESTAMPTZ,
    revoked_at  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT fk_email_ver_tokens_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT uq_email_ver_tokens_hash UNIQUE (token_hash),
    CONSTRAINT chk_email_ver_tokens_hash_len CHECK (LENGTH(BTRIM(token_hash)) = 64),
    CONSTRAINT chk_email_ver_tokens_expiry_after_create CHECK (expires_at > created_at)
);

CREATE INDEX idx_email_ver_tokens_user_active
    ON email_verification_tokens (user_id, expires_at)
    WHERE consumed_at IS NULL AND revoked_at IS NULL;
