package com.tomatolive.payment.domain;

import com.tomatolive.order.domain.Order;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private PaymentRecordStatus status = PaymentRecordStatus.PENDING;

    @Column(name = "provider", nullable = false, length = 40)
    private String provider = "WEBHOOK_MOCK";

    @Column(name = "provider_reference", length = 128)
    private String providerReference;

    @Column(name = "last_event_timestamp")
    private Long lastEventTimestamp;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Payment() {
    }

    public Payment(Order order, int attemptNumber, String provider) {
        this.order = order;
        this.attemptNumber = attemptNumber;
        this.amount = order.getTotalAmount().setScale(2, RoundingMode.HALF_UP);
        this.currency = order.getCurrency();
        this.status = PaymentRecordStatus.PENDING;
        this.provider = provider;
    }

    public void markSucceeded(String eventId, long eventTimestamp, Instant now) {
        this.status = PaymentRecordStatus.SUCCEEDED;
        this.providerReference = eventId;
        this.lastEventTimestamp = eventTimestamp;
        this.paidAt = now;
        this.failedAt = null;
    }

    public void markFailed(String eventId, long eventTimestamp, Instant now) {
        this.status = PaymentRecordStatus.FAILED;
        this.providerReference = eventId;
        this.lastEventTimestamp = eventTimestamp;
        this.failedAt = now;
        this.paidAt = null;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public PaymentRecordStatus getStatus() {
        return status;
    }

    public String getProvider() {
        return provider;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public Long getLastEventTimestamp() {
        return lastEventTimestamp;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public Instant getFailedAt() {
        return failedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
