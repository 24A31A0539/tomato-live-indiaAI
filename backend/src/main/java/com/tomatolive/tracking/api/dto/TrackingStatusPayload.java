package com.tomatolive.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;

import java.time.Instant;
import java.util.UUID;

public record TrackingStatusPayload(
        @JsonProperty("order_id") UUID orderId,
        OrderStatus status,
        @JsonProperty("payment_status") PaymentStatus paymentStatus,
        @JsonProperty("dispatch_status") DispatchStatus dispatchStatus,
        EtaPayload eta,
        Instant timestamp
) {
}
