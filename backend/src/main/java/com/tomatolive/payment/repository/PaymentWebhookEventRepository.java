package com.tomatolive.payment.repository;

import com.tomatolive.payment.domain.PaymentWebhookEvent;
import com.tomatolive.payment.domain.WebhookProcessingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, UUID> {

    Optional<PaymentWebhookEvent> findByEventId(String eventId);

    @Query("""
            SELECT MAX(e.signatureTimestamp) FROM PaymentWebhookEvent e
            WHERE e.orderId = :orderId
              AND e.processingStatus = :status
            """)
    Optional<Long> findLatestProcessedTimestamp(
            @Param("orderId") UUID orderId,
            @Param("status") WebhookProcessingStatus status
    );

    long countByOrderId(UUID orderId);

    long countByOrderIdAndProcessingStatus(UUID orderId, WebhookProcessingStatus status);
}
