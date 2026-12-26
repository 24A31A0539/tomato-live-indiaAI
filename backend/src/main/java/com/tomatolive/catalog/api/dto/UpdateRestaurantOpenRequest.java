package com.tomatolive.catalog.api.dto;

import jakarta.validation.constraints.NotNull;

public record UpdateRestaurantOpenRequest(
        @NotNull(message = "open is required")
        Boolean open
) {
}
