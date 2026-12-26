package com.tomatolive.identity.event;

import java.time.Instant;
import java.util.UUID;

/**
 * In-memory event dispatched strictly AFTER_COMMIT.
 * Contains the plaintext 6-digit OTP only transiently for outbound email delivery.
 */
public record VerificationEmailRequestedEvent(
        UUID userId,
        String email,
        String fullName,
        String otp,
        Instant expiresAt
) {
    @Override
    public String toString() {
        // Guard against accidental OTP or PII exposure if this event is ever logged
        return "VerificationEmailRequestedEvent[userId=" + userId + ", expiresAt=" + expiresAt + "]";
    }
}
