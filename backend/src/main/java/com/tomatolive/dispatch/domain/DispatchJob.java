package com.tomatolive.dispatch.domain;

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
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_jobs")
public class DispatchJob {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, unique = true)
    private Order order;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 30)
    private DispatchJobState state = DispatchJobState.SEARCHING;

    @Column(name = "generation", nullable = false)
    private long generation = 1L;

    @Column(name = "retry_count", nullable = false)
    private int retryCount = 0;

    @Column(name = "offer_round", nullable = false)
    private int offerRound = 0;

    @Column(name = "next_retry_at", nullable = false)
    private Instant nextRetryAt;

    @Column(name = "needs_attention", nullable = false)
    private boolean needsAttention = false;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "first_ready_at", nullable = false, updatable = false)
    private Instant firstReadyAt;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DispatchJob() {
    }

    public DispatchJob(Order order, Instant now) {
        this.order = order;
        this.state = DispatchJobState.SEARCHING;
        this.generation = 1L;
        this.retryCount = 0;
        this.offerRound = 0;
        this.nextRetryAt = now;
        this.needsAttention = false;
        this.firstReadyAt = now;
        this.updatedAt = now;
    }

    public void markOffered(Instant now) {
        this.offerRound += 1;
        this.state = DispatchJobState.OFFERED;
        this.lastError = null;
        this.updatedAt = now;
    }

    public void markAssigned(Instant now) {
        this.state = DispatchJobState.ASSIGNED;
        this.needsAttention = false;
        this.lastError = null;
        this.assignedAt = now;
        this.updatedAt = now;
    }

    /**
     * Permanently cancels this dispatch job and bumps generation so any in-flight stream events are fenced out.
     * Clears assignedAt to satisfy chk_dispatch_jobs_assigned_at.
     */
    public void cancel(Instant now) {
        this.state = DispatchJobState.CANCELLED;
        this.generation += 1L;
        this.needsAttention = false;
        this.assignedAt = null;
        this.lastError = "Order cancelled";
        this.updatedAt = now;
    }

    /**
     * Advances to a new fencing generation and schedules the next retry round.
     */
    public void scheduleRetry(Instant nextRetryAt, String reason, int attentionThreshold, Instant now) {
        this.state = DispatchJobState.SEARCHING;
        this.generation += 1L;
        this.retryCount += 1;
        this.nextRetryAt = nextRetryAt;
        this.needsAttention = this.retryCount >= attentionThreshold;
        this.lastError = reason;
        this.updatedAt = now;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.firstReadyAt == null) {
            this.firstReadyAt = now;
        }
        if (this.nextRetryAt == null) {
            this.nextRetryAt = now;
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

    public DispatchJobState getState() {
        return state;
    }

    public long getGeneration() {
        return generation;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public int getOfferRound() {
        return offerRound;
    }

    public Instant getNextRetryAt() {
        return nextRetryAt;
    }

    public boolean isNeedsAttention() {
        return needsAttention;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getFirstReadyAt() {
        return firstReadyAt;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
