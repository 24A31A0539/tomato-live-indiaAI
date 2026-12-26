package com.tomatolive.rider.api.dto;

import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.VehicleType;
import com.tomatolive.rider.domain.RiderApplication;

import java.time.Instant;
import java.util.UUID;

/**
 * Admin-only rider application view including verified applicant account identity.
 * Never exposes password hashes, tokens, or authentication secrets.
 */
public record AdminRiderApplicationResponse(
        UUID id,
        UUID userId,
        String applicantName,
        String applicantEmail,
        String applicantPhone,
        VehicleType vehicleType,
        String vehicleNumber,
        String licenseNumber,
        ApplicationStatus status,
        String rejectionReason,
        UUID reviewedBy,
        Instant reviewedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static AdminRiderApplicationResponse from(RiderApplication app) {
        User applicant = app.getUser();
        return new AdminRiderApplicationResponse(
                app.getId(),
                applicant.getId(),
                applicant.getFullName(),
                applicant.getEmail(),
                applicant.getPhone(),
                app.getVehicleType(),
                app.getVehicleNumber(),
                app.getLicenseNumber(),
                app.getStatus(),
                app.getRejectionReason(),
                app.getReviewedBy() != null ? app.getReviewedBy().getId() : null,
                app.getReviewedAt(),
                app.getCreatedAt(),
                app.getUpdatedAt()
        );
    }
}
