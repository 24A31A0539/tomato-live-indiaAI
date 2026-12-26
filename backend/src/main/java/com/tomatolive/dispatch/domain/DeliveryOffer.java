package com.tomatolive.dispatch.domain;

import com.tomatolive.identity.domain.RiderProfile;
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

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "delivery_offers")
public class DeliveryOffer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rider_id", nullable = false)
    private RiderProfile rider;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DeliveryOfferStatus status = DeliveryOfferStatus.PENDING;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Column(name = "distance_meters")
    private Integer distanceMeters;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DeliveryOffer() {
    }

    public DeliveryOffer(Order order, RiderProfile rider, int attemptNumber, Integer distanceMeters, Instant expiresAt) {
        this.order = order;
        this.rider = rider;
        this.status = DeliveryOfferStatus.PENDING;
        this.attemptNumber = attemptNumber;
        this.distanceMeters = distanceMeters;
        this.expiresAt = expiresAt;
    }

    public void accept(Instant now) {
        this.status = DeliveryOfferStatus.ACCEPTED;
        this.respondedAt = now;
    }

    public void reject(Instant now) {
        this.status = DeliveryOfferStatus.REJECTED;
        this.respondedAt = now;
    }

    public void expire(Instant now) {
        this.status = DeliveryOfferStatus.EXPIRED;
        this.respondedAt = now;
    }

    public void cancel(Instant now) {
        this.status = DeliveryOfferStatus.CANCELLED;
        this.respondedAt = now;
    }

    public boolean isExpiredAt(Instant now) {
        return now.isAfter(this.expiresAt);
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

    public RiderProfile getRider() {
        return rider;
    }

    public DeliveryOfferStatus getStatus() {
        return status;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public Integer getDistanceMeters() {
        return distanceMeters;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRespondedAt() {
        return respondedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
