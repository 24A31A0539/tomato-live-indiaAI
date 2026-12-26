package com.tomatolive.tracking.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Internal Spring domain event published when a rider accepts an offer.
 * Intentionally carries NO order status or status rank.
 * Consumed strictly via @TransactionalEventListener(phase = AFTER_COMMIT).
 */
public record OrderRiderAssignedEvent(
        UUID orderId,
        UUID riderId,
        Instant assignedAt
) {
}
