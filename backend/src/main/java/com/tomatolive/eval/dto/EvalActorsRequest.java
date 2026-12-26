package com.tomatolive.eval.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * Exact official request payload for POST /api/eval/actors.
 */
public record EvalActorsRequest(
        @Min(value = 0, message = "riders must be >= 0")
        int riders,

        @Min(value = 0, message = "restaurants must be >= 0")
        int restaurants,

        @Min(value = 0, message = "customers must be >= 0")
        int customers,

        @Valid
        @NotNull(message = "near is required")
        Location near,

        @JsonProperty("rider_capacity")
        @Min(value = 1, message = "rider_capacity must be >= 1")
        Integer riderCapacity
) {
    public int resolvedRiderCapacity() {
        return riderCapacity == null ? 1 : riderCapacity;
    }

    public record Location(
            @NotNull(message = "near.lat is required")
            @DecimalMin(value = "-90.0", message = "near.lat must be >= -90")
            @DecimalMax(value = "90.0", message = "near.lat must be <= 90")
            BigDecimal lat,

            @NotNull(message = "near.lng is required")
            @DecimalMin(value = "-180.0", message = "near.lng must be >= -180")
            @DecimalMax(value = "180.0", message = "near.lng must be <= 180")
            BigDecimal lng
    ) {
    }
}
