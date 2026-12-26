package com.tomatolive.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.order.domain.DispatchStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Carries rider assignment details ONLY.
 * Intentionally excludes order status, status rank, and payment status so a delayed
 * rider_assigned event can never overwrite or regress order status on the client.
 */
public record TrackingRiderAssignedPayload(
        @JsonProperty("order_id") UUID orderId,
        @JsonProperty("dispatch_status") DispatchStatus dispatchStatus,
        RiderTrackingPayload rider,
        EtaPayload eta,
        @JsonProperty("assigned_at") Instant assignedAt
) {
}
