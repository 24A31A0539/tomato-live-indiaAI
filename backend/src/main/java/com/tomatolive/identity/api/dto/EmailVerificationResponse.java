package com.tomatolive.identity.api.dto;

import com.tomatolive.identity.domain.UserStatus;

import java.time.Instant;

public record EmailVerificationResponse(
        boolean verified,
        UserStatus status,
        boolean emailVerified,
        Instant emailVerifiedAt
) {
}
