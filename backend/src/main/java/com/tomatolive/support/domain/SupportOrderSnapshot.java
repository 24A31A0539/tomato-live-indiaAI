package com.tomatolive.support.domain;

import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJobState;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import com.tomatolive.tracking.api.dto.EtaPayload;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Combined read-only view of an order assembled from:
 * 1) A consistent PostgreSQL REPEATABLE_READ transaction (pgReadAt), and
 * 2) A separate Redis location metadata read (redisCheckedAt).
 *
 * PostgreSQL and Redis are NOT treated as a single cross-store atomic snapshot.
 */
public record SupportOrderSnapshot(
        UUID orderId,
        UUID customerUserId,
        OrderStatus status,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        Instant orderCreatedAt,
        Instant orderUpdatedAt,
        BigDecimal restaurantLat,
        BigDecimal restaurantLng,
        BigDecimal deliveryLat,
        BigDecimal deliveryLng,
        List<StatusMilestone> statusHistory,
        PaymentEvidence payment,
        DispatchEvidence dispatch,
        Map<DeliveryOfferStatus, Long> offerCounts,
        RiderEvidence rider,
        EtaPayload eta,
        Double baselineRestToDeliverySeconds,
        Instant pgReadAt,
        Instant redisCheckedAt,
        boolean redisAvailable
) {
    public record StatusMilestone(
            OrderStatus fromStatus,
            OrderStatus toStatus,
            String changedByRole,
            Instant changedAt
    ) {
    }

    public record PaymentEvidence(
            int attemptCount,
            PaymentRecordStatus latestStatus,
            Instant latestAttemptCreatedAt,
            Instant paidAt,
            Instant lastFailedAt,
            boolean anyFailedAttempt,
            long webhookEventCount,
            long ignoredWebhookEventCount
    ) {
    }

    public record DispatchEvidence(
            DispatchJobState state,
            int retryCount,
            int offerRound,
            boolean needsAttention,
            String lastError,
            Instant firstReadyAt,
            Instant assignedAt,
            Instant updatedAt
    ) {
    }

    public record RiderEvidence(
            UUID riderId,
            boolean assigned,
            Boolean online,
            String locationSource, // REDIS_LIVE | POSTGRES_FALLBACK | NONE
            BigDecimal latitude,
            BigDecimal longitude,
            Instant locationRecordedAt,
            Long locationAgeSeconds,
            boolean locationFresh,
            Double distanceToDestinationKm
    ) {
        public static RiderEvidence unassigned() {
            return new RiderEvidence(null, false, null, "NONE", null, null, null, null, false, null);
        }
    }

    public Instant statusTimestamp(OrderStatus target) {
        for (int i = statusHistory.size() - 1; i >= 0; i--) {
            if (statusHistory.get(i).toStatus() == target) {
                return statusHistory.get(i).changedAt();
            }
        }
        return null;
    }

    public long offerCount(DeliveryOfferStatus status) {
        return offerCounts.getOrDefault(status, 0L);
    }
}
