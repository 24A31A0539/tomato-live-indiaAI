package com.tomatolive.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_webhook_events")
public class PaymentWebhookEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "event_id", nullable = false, unique = true, length = 128)
    private String eventId;

    @Column(name = "event_type", nullable = false, length = 80)
    private String eventType;

    @Column(name = "order_id")
    private UUID orderId;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "amount", precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "signature_timestamp", nullable = false)
    private long signatureTimestamp;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", nullable = false, length = 30)
    private WebhookProcessingStatus processingStatus;

    @Column(name = "processing_note", length = 120)
    private String processingNote;

    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    protected PaymentWebhookEvent() {
    }

    public PaymentWebhookEvent(
            String eventId,
            String eventType,
            UUID orderId,
            UUID paymentId,
            BigDecimal amount,
            long signatureTimestamp,
            WebhookProcessingStatus processingStatus,
            String processingNote,
            String payload
    ) {
        this.eventId = eventId.trim();
        this.eventType = eventType.trim();
        this.orderId = orderId;
        this.paymentId = paymentId;
        this.amount = amount;
        this.signatureTimestamp = signatureTimestamp;
        this.processingStatus = processingStatus;
        this.processingNote = processingNote;
        this.payload = payload;
    }

    @PrePersist
    void onCreate() {
        if (this.processedAt == null) {
            this.processedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public String getEventId() {
        return eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public long getSignatureTimestamp() {
        return signatureTimestamp;
    }

    public WebhookProcessingStatus getProcessingStatus() {
        return processingStatus;
    }

    public String getProcessingNote() {
        return processingNote;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
