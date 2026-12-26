package com.tomatolive.identity.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe default sender when EMAIL_PROVIDER=DISABLED.
 * Never logs plaintext OTPs, credentials, or recipient PII.
 */
public class NoOpEmailVerificationSender implements EmailVerificationSender {

    private static final Logger log = LoggerFactory.getLogger(NoOpEmailVerificationSender.class);

    @Override
    public void sendVerificationEmail(
            UUID userId,
            String recipientEmail,
            String recipientName,
            String otp,
            Instant expiresAt
    ) {
        log.info("event=VERIFICATION_OTP_EMAIL_SKIPPED_PROVIDER_DISABLED user_id={} expires_at={}", userId, expiresAt);
    }
}
