package com.tomatolive.catalog.api.dto;

import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.catalog.domain.RestaurantApplication;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RestaurantApplicationResponse(
        UUID id,
        UUID userId,
        String restaurantName,
        String description,
        String businessLicenseRef,
        String contactPhone,
        String addressLine,
        BigDecimal latitude,
        BigDecimal longitude,
        ApplicationStatus status,
        String rejectionReason,
        UUID reviewedBy,
        Instant reviewedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static RestaurantApplicationResponse from(RestaurantApplication app) {
        return new RestaurantApplicationResponse(
                app.getId(),
                app.getUser().getId(),
                app.getRestaurantName(),
                app.getDescription(),
                app.getBusinessLicenseRef(),
                app.getContactPhone(),
                app.getAddressLine(),
                app.getLatitude(),
                app.getLongitude(),
                app.getStatus(),
                app.getRejectionReason(),
                app.getReviewedBy() != null ? app.getReviewedBy().getId() : null,
                app.getReviewedAt(),
                app.getCreatedAt(),
                app.getUpdatedAt()
        );
    }
}
