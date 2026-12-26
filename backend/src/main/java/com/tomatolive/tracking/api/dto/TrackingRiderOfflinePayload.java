package com.tomatolive.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

public record TrackingRiderOfflinePayload(
        @JsonProperty("order_id") UUID orderId,
        @JsonProperty("rider_id") UUID riderId,
        boolean online,
        @JsonProperty("location_stale") boolean locationStale,
        @JsonProperty("last_location_at") Instant lastLocationAt,
        Instant timestamp
) {
}
