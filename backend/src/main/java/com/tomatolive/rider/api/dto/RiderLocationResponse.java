package com.tomatolive.rider.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RiderLocationResponse(
        @JsonProperty("rider_id") UUID riderId,
        BigDecimal lat,
        BigDecimal lng,
        Instant timestamp,
        boolean online,
        boolean accepted
) {
}
