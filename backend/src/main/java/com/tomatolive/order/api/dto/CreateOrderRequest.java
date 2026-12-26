package com.tomatolive.order.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Customer order creation payload.
 * Intentionally excludes prices, totals, currency, status, paymentStatus, and dispatchStatus
 * so client-supplied monetary or lifecycle values are always ignored.
 */
public record CreateOrderRequest(
        @NotNull(message = "restaurantId is required")
        UUID restaurantId,

        @NotEmpty(message = "items must not be empty")
        @Valid
        List<OrderItemInput> items,

        @Size(max = 500, message = "deliveryAddress must be at most 500 characters")
        String deliveryAddress,

        @DecimalMin(value = "-90.0", message = "deliveryLatitude must be >= -90")
        @DecimalMax(value = "90.0", message = "deliveryLatitude must be <= 90")
        BigDecimal deliveryLatitude,

        @DecimalMin(value = "-180.0", message = "deliveryLongitude must be >= -180")
        @DecimalMax(value = "180.0", message = "deliveryLongitude must be <= 180")
        BigDecimal deliveryLongitude
) {
    public record OrderItemInput(
            @NotNull(message = "menuItemId is required")
            UUID menuItemId,

            @Min(value = 1, message = "quantity must be between 1 and 100")
            @Max(value = 100, message = "quantity must be between 1 and 100")
            int quantity
    ) {
    }
}
