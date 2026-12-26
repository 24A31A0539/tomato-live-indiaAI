package com.tomatolive.catalog.api.dto;

import com.tomatolive.identity.domain.RestaurantProfile;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RestaurantResponse(
        UUID id,
        String restaurantName,
        String description,
        String contactPhone,
        String addressLine,
        BigDecimal latitude,
        BigDecimal longitude,
        boolean open,
        Instant createdAt,
        Instant updatedAt
) {
    public static RestaurantResponse from(RestaurantProfile profile) {
        return new RestaurantResponse(
                profile.getId(),
                profile.getRestaurantName(),
                profile.getDescription(),
                profile.getContactPhone(),
                profile.getAddressLine(),
                profile.getLatitude(),
                profile.getLongitude(),
                profile.isOpen(),
                profile.getCreatedAt(),
                profile.getUpdatedAt()
        );
    }
}
