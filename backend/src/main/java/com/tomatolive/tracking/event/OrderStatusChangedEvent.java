package com.tomatolive.tracking.event;

import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Internal Spring domain event published inside order-status transactions.
 * Consumed strictly via @TransactionalEventListener(phase = AFTER_COMMIT).
 */
public record OrderStatusChangedEvent(
        UUID orderId,
        OrderStatus status,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        Instant updatedAt
) {
}
