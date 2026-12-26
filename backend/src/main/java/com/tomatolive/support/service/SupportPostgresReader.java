package com.tomatolive.support.service;

import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.repository.DeliveryOfferRepository;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatusHistory;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderStatusHistoryRepository;
import com.tomatolive.payment.domain.Payment;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import com.tomatolive.payment.domain.WebhookProcessingStatus;
import com.tomatolive.payment.repository.PaymentRepository;
import com.tomatolive.payment.repository.PaymentWebhookEventRepository;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Separate Spring bean so @Transactional(readOnly = true, REPEATABLE_READ) is genuinely
 * applied by the proxy (no self-invocation bypass). All PostgreSQL reads execute under
 * one consistent database snapshot; Redis location metadata is read separately afterwards.
 */
@Component
public class SupportPostgresReader {

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final DispatchJobRepository dispatchJobRepository;
    private final DeliveryOfferRepository deliveryOfferRepository;

    public SupportPostgresReader(
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            PaymentRepository paymentRepository,
            PaymentWebhookEventRepository webhookEventRepository,
            DispatchJobRepository dispatchJobRepository,
            DeliveryOfferRepository deliveryOfferRepository
    ) {
        this.orderRepository = orderRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.paymentRepository = paymentRepository;
        this.webhookEventRepository = webhookEventRepository;
        this.dispatchJobRepository = dispatchJobRepository;
        this.deliveryOfferRepository = deliveryOfferRepository;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PgOrderBundle readBundle(UUID orderId, Instant readAt) {
        OrderRepository.OrderTrackingSnapshotRow row = orderRepository.findTrackingSnapshotById(orderId).orElse(null);
        if (row == null) {
            return null;
        }
        Instant orderCreatedAt = orderRepository.findById(orderId)
                .map(Order::getCreatedAt)
                .orElse(row.getUpdatedAt());

        List<SupportOrderSnapshot.StatusMilestone> history = statusHistoryRepository
                .findByOrderIdOrderByChangedAtAsc(orderId)
                .stream()
                .map(this::toMilestone)
                .toList();

        List<Payment> payments = paymentRepository.findByOrderIdOrderByAttemptNumberDesc(orderId);
        Payment latestPayment = payments.isEmpty() ? null : payments.get(0);
        Instant paidAt = payments.stream()
                .filter(p -> p.getStatus() == PaymentRecordStatus.SUCCEEDED && p.getPaidAt() != null)
                .map(Payment::getPaidAt)
                .findFirst()
                .orElse(null);
        Instant lastFailedAt = payments.stream()
                .filter(p -> p.getStatus() == PaymentRecordStatus.FAILED && p.getFailedAt() != null)
                .map(Payment::getFailedAt)
                .findFirst()
                .orElse(null);
        boolean anyFailed = payments.stream().anyMatch(p -> p.getStatus() == PaymentRecordStatus.FAILED);

        long webhookCount = webhookEventRepository.countByOrderId(orderId);
        long ignoredWebhookCount = webhookEventRepository.countByOrderIdAndProcessingStatus(
                orderId,
                WebhookProcessingStatus.IGNORED
        );

        SupportOrderSnapshot.PaymentEvidence paymentEvidence = new SupportOrderSnapshot.PaymentEvidence(
                payments.size(),
                latestPayment != null ? latestPayment.getStatus() : null,
                latestPayment != null ? latestPayment.getCreatedAt() : null,
                paidAt,
                lastFailedAt,
                anyFailed,
                webhookCount,
                ignoredWebhookCount
        );

        SupportOrderSnapshot.DispatchEvidence dispatchEvidence = dispatchJobRepository.findByOrderId(orderId)
                .map(this::toDispatchEvidence)
                .orElse(null);

        Map<DeliveryOfferStatus, Long> offerCounts = new EnumMap<>(DeliveryOfferStatus.class);
        for (DeliveryOfferRepository.OfferStatusCountProjection p : deliveryOfferRepository.countGroupedByStatusForOrder(orderId)) {
            offerCounts.put(p.getStatus(), p.getCount());
        }

        return new PgOrderBundle(row, orderCreatedAt, history, paymentEvidence, dispatchEvidence, offerCounts, readAt);
    }

    private SupportOrderSnapshot.StatusMilestone toMilestone(OrderStatusHistory h) {
        return new SupportOrderSnapshot.StatusMilestone(
                h.getFromStatus(),
                h.getToStatus(),
                h.getChangedByRole().name(),
                h.getChangedAt()
        );
    }

    private SupportOrderSnapshot.DispatchEvidence toDispatchEvidence(DispatchJob job) {
        return new SupportOrderSnapshot.DispatchEvidence(
                job.getState(),
                job.getRetryCount(),
                job.getOfferRound(),
                job.isNeedsAttention(),
                job.getLastError(),
                job.getFirstReadyAt(),
                job.getAssignedAt(),
                job.getUpdatedAt()
        );
    }

    public record PgOrderBundle(
            OrderRepository.OrderTrackingSnapshotRow row,
            Instant orderCreatedAt,
            List<SupportOrderSnapshot.StatusMilestone> history,
            SupportOrderSnapshot.PaymentEvidence payment,
            SupportOrderSnapshot.DispatchEvidence dispatch,
            Map<DeliveryOfferStatus, Long> offerCounts,
            Instant pgReadAt
    ) {
    }
}
