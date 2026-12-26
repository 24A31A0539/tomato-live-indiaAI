package com.tomatolive.rider.api.dto;

import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.VehicleType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Authenticated rider self-status / capacity view (or admin view).
 */
public record RiderProfileResponse(
        UUID riderId,
        VehicleType vehicleType,
        String vehicleNumber,
        boolean online,
        Instant lastLocationAt,
        BigDecimal lastLatitude,
        BigDecimal lastLongitude,
        int maxCapacity,
        int reservedCapacity,
        int activeCapacity
) {
    public static RiderProfileResponse from(RiderProfile profile) {
        return new RiderProfileResponse(
                profile.getId(),
                profile.getVehicleType(),
                profile.getVehicleNumber(),
                profile.isOnline(),
                profile.getLastLocationAt(),
                profile.getLastLatitude(),
                profile.getLastLongitude(),
                profile.getMaxCapacity(),
                profile.getReservedCapacity(),
                profile.getActiveCapacity()
        );
    }
}
