package com.tomatolive.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TrackingSnapshotPayload(
        @JsonProperty("order_id") UUID orderId,
        OrderStatus status,
        @JsonProperty("payment_status") PaymentStatus paymentStatus,
        @JsonProperty("dispatch_status") DispatchStatus dispatchStatus,
        @JsonProperty("updated_at") Instant updatedAt,
        RestaurantCoords restaurant,
        DeliveryCoords delivery,
        RiderTrackingPayload rider,
        EtaPayload eta,
        @JsonProperty("replay_gap") boolean replayGap,
        boolean degraded
) {
    public record RestaurantCoords(UUID id, BigDecimal lat, BigDecimal lng) {
    }

    public record DeliveryCoords(BigDecimal lat, BigDecimal lng) {
    }
}
