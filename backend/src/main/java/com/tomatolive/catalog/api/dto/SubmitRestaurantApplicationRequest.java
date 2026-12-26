package com.tomatolive.catalog.api.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record SubmitRestaurantApplicationRequest(
        @NotBlank(message = "restaurantName is required")
        @Size(max = 150, message = "restaurantName must be at most 150 characters")
        String restaurantName,

        @Size(max = 500, message = "description must be at most 500 characters")
        String description,

        @Size(max = 100, message = "businessLicenseRef must be at most 100 characters")
        String businessLicenseRef,

        @Size(max = 30, message = "contactPhone must be at most 30 characters")
        String contactPhone,

        @NotBlank(message = "addressLine is required")
        @Size(max = 500, message = "addressLine must be at most 500 characters")
        String addressLine,

        @NotNull(message = "latitude is required")
        @DecimalMin(value = "-90.0", message = "latitude must be >= -90")
        @DecimalMax(value = "90.0", message = "latitude must be <= 90")
        BigDecimal latitude,

        @NotNull(message = "longitude is required")
        @DecimalMin(value = "-180.0", message = "longitude must be >= -180")
        @DecimalMax(value = "180.0", message = "longitude must be <= 180")
        BigDecimal longitude
) {
}
