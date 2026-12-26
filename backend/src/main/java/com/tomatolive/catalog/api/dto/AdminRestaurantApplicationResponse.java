package com.tomatolive.catalog.api.dto;

import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.catalog.domain.RestaurantApplication;
import com.tomatolive.identity.domain.User;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Admin-only restaurant application view including verified applicant account identity.
 * Never exposes password hashes, tokens, or authentication secrets.
 */
public record AdminRestaurantApplicationResponse(
        UUID id,
        UUID userId,
        String applicantName,
        String applicantEmail,
        String applicantPhone,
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
    public static AdminRestaurantApplicationResponse from(RestaurantApplication app) {
        User applicant = app.getUser();
        return new AdminRestaurantApplicationResponse(
                app.getId(),
                applicant.getId(),
                applicant.getFullName(),
                applicant.getEmail(),
                applicant.getPhone(),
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
