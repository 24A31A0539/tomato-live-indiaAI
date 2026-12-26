package com.tomatolive.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TrackingLocationPayload(
        @JsonProperty("order_id") UUID orderId,
        @JsonProperty("rider_id") UUID riderId,
        BigDecimal lat,
        BigDecimal lng,
        @JsonProperty("location_timestamp") Instant locationTimestamp,
        boolean online,
        EtaPayload eta
) {
}
