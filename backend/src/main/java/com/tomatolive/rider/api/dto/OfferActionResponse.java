package com.tomatolive.rider.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.dispatch.domain.DeliveryOfferStatus;

import java.time.Instant;
import java.util.UUID;

public record OfferActionResponse(
        @JsonProperty("offer_id") UUID offerId,
        @JsonProperty("order_id") UUID orderId,
        @JsonProperty("rider_id") UUID riderId,
        DeliveryOfferStatus status,
        @JsonProperty("responded_at") Instant respondedAt
) {
}
