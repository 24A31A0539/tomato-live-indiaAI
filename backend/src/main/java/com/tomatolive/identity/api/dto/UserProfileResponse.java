package com.tomatolive.identity.api.dto;

import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.UserStatus;

import java.util.Set;
import java.util.UUID;

public record UserProfileResponse(
        UUID userId,
        String email,
        String fullName,
        String phone,
        UserStatus status,
        boolean emailVerified,
        Set<RoleName> roles,
        UUID customerId,
        UUID restaurantId,
        UUID riderId
) {
}
