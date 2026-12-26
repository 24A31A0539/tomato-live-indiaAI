package com.tomatolive.catalog.api.dto;

import jakarta.validation.constraints.NotNull;

public record UpdateMenuItemAvailabilityRequest(
        @NotNull(message = "isAvailable is required")
        Boolean isAvailable
) {
}
