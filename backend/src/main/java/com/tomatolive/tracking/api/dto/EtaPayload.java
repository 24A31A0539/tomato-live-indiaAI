package com.tomatolive.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record EtaPayload(
        long seconds,
        long minutes,
        String source,
        @JsonProperty("calculated_at") Instant calculatedAt
) {
}
