package com.tomatolive.identity.service;

import java.time.Instant;
import java.util.UUID;

public interface EmailVerificationSender {
    void sendVerificationEmail(UUID userId, String recipientEmail, String recipientName, String otp, Instant expiresAt);
}
