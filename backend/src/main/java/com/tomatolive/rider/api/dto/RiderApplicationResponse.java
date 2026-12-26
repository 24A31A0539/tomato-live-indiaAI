package com.tomatolive.rider.api.dto;

import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.identity.domain.VehicleType;
import com.tomatolive.rider.domain.RiderApplication;

import java.time.Instant;
import java.util.UUID;

public record RiderApplicationResponse(
        UUID id,
        UUID userId,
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
    public static RiderApplicationResponse from(RiderApplication app) {
        return new RiderApplicationResponse(
                app.getId(),
                app.getUser().getId(),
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
