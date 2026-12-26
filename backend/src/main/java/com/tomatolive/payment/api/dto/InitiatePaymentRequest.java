package com.tomatolive.payment.api.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record InitiatePaymentRequest(
        @NotNull(message = "orderId is required")
        UUID orderId
) {
}
