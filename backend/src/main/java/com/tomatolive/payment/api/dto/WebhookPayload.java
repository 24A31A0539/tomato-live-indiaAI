package com.tomatolive.payment.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

public record WebhookPayload(
        String id,
        String type,
        WebhookData data
) {
    public record WebhookData(
            @JsonProperty("order_id")
            String orderId,
            BigDecimal amount
    ) {
    }
}
