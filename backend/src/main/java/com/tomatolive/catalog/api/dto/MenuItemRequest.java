package com.tomatolive.catalog.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record MenuItemRequest(
        @NotBlank(message = "name is required")
        @Size(max = 150, message = "name must be at most 150 characters")
        String name,

        @Size(max = 500, message = "description must be at most 500 characters")
        String description,

        @Size(max = 80, message = "category must be at most 80 characters")
        String category,

        @NotNull(message = "price is required")
        @DecimalMin(value = "0.00", message = "price must be >= 0")
        @Digits(integer = 8, fraction = 2, message = "price must have at most 8 integer digits and 2 decimals")
        BigDecimal price,

        @Pattern(regexp = "^[A-Za-z]{3}$", message = "currency must be a 3-letter ISO code")
        String currency,

        @Size(max = 500, message = "imageUrl must be at most 500 characters")
        String imageUrl,

        Boolean isVeg,

        Boolean isAvailable
) {
    public boolean resolvedVeg() {
        return Boolean.TRUE.equals(isVeg);
    }

    public boolean resolvedAvailable() {
        return isAvailable == null || isAvailable;
    }
}
