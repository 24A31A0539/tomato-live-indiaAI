package com.tomatolive.rider.api.dto;

import com.tomatolive.identity.domain.VehicleType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record SubmitRiderApplicationRequest(
        @NotNull(message = "vehicleType is required")
        VehicleType vehicleType,

        @Size(max = 40, message = "vehicleNumber must be at most 40 characters")
        String vehicleNumber,

        @Size(max = 60, message = "licenseNumber must be at most 60 characters")
        String licenseNumber
) {
}
