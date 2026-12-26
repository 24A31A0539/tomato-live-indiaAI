package com.tomatolive.order.domain;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.CustomerProfile;
import org.springframework.http.HttpStatus;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import jakarta.persistence.CascadeType;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private CustomerProfile customer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "restaurant_id", nullable = false)
    private RestaurantProfile restaurant;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rider_id")
    private RiderProfile rider;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private OrderStatus status = OrderStatus.PLACED;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 30)
    private PaymentStatus paymentStatus = PaymentStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "dispatch_status", nullable = false, length = 30)
    private DispatchStatus dispatchStatus = DispatchStatus.IDLE;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "delivery_address", nullable = false, length = 500)
    private String deliveryAddress;

    @Column(name = "delivery_latitude", precision = 9, scale = 6)
    private BigDecimal deliveryLatitude;

    @Column(name = "delivery_longitude", precision = 9, scale = 6)
    private BigDecimal deliveryLongitude;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_hash", nullable = false, length = 64, columnDefinition = "bpchar(64)")
    private String requestHash;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private User cancelledBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancelled_by_role", length = 20)
    private RoleName cancelledByRole;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("createdAt ASC, id ASC")
    private List<OrderItem> items = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Order() {
    }

    public Order(
            CustomerProfile customer,
            RestaurantProfile restaurant,
            String currency,
            BigDecimal totalAmount,
            String deliveryAddress,
            BigDecimal deliveryLatitude,
            BigDecimal deliveryLongitude,
            String idempotencyKey,
            String requestHash
    ) {
        this.customer = customer;
        this.restaurant = restaurant;
        this.rider = null;
        this.status = OrderStatus.PLACED;
        this.paymentStatus = PaymentStatus.PENDING;
        this.dispatchStatus = DispatchStatus.IDLE;
        this.currency = currency;
        this.totalAmount = totalAmount.setScale(2, RoundingMode.HALF_UP);
        this.deliveryAddress = deliveryAddress.trim();
        this.deliveryLatitude = deliveryLatitude;
        this.deliveryLongitude = deliveryLongitude;
        this.idempotencyKey = idempotencyKey.trim();
        this.requestHash = requestHash;
    }

    public void addItem(OrderItem item) {
        this.items.add(item);
        item.attachToOrder(this);
    }

    /**
     * Marks this order as paid without altering the external order status lifecycle.
     */
    public void markPaymentPaid() {
        this.paymentStatus = PaymentStatus.PAID;
    }

    /**
     * Marks a non-paid order's payment attempt as failed. Never downgrades an already PAID order.
     */
    public void markPaymentFailed() {
        if (this.paymentStatus != PaymentStatus.PAID) {
            this.paymentStatus = PaymentStatus.FAILED;
        }
    }

    /**
     * Guard enforcing that unpaid orders can never transition from PLACED to ACCEPTED.
     */
    public void ensurePaidBeforeAcceptance() {
        if (this.paymentStatus != PaymentStatus.PAID) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_PAID",
                    "Order must have payment_status = PAID before it can be accepted.");
        }
    }

    /**
     * Updates the external order status without modifying payment_status or dispatch_status.
     */
    public void transitionTo(OrderStatus nextStatus) {
        this.status = nextStatus;
    }

    public void markDispatchSearching() {
        this.dispatchStatus = DispatchStatus.SEARCHING;
    }

    public void markDispatchOffered() {
        this.dispatchStatus = DispatchStatus.OFFERED;
    }

    public void assignRider(RiderProfile rider) {
        this.rider = rider;
        this.dispatchStatus = DispatchStatus.ASSIGNED;
    }

    public void clearAssignedRider() {
        this.rider = null;
    }

    public void markDispatchCancelled() {
        this.dispatchStatus = DispatchStatus.CANCELLED;
    }

    /**
     * Transitions this order to the terminal CANCELLED state with full audit metadata.
     * Does not mutate payment_status; payment refund handling stays explicit.
     */
    public void cancel(User actor, RoleName actorRole, String reason, Instant now) {
        this.status = OrderStatus.CANCELLED;
        this.dispatchStatus = DispatchStatus.CANCELLED;
        this.cancelledAt = now;
        this.cancelledBy = actor;
        this.cancelledByRole = actorRole;
        String trimmed = reason != null ? reason.trim() : null;
        this.cancellationReason = (trimmed != null && !trimmed.isEmpty()) ? trimmed : null;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public User getCancelledBy() {
        return cancelledBy;
    }

    public RoleName getCancelledByRole() {
        return cancelledByRole;
    }

    public String getCancellationReason() {
        return cancellationReason;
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

    public CustomerProfile getCustomer() {
        return customer;
    }

    public RestaurantProfile getRestaurant() {
        return restaurant;
    }

    public RiderProfile getRider() {
        return rider;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public PaymentStatus getPaymentStatus() {
        return paymentStatus;
    }

    public DispatchStatus getDispatchStatus() {
        return dispatchStatus;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public String getDeliveryAddress() {
        return deliveryAddress;
    }

    public BigDecimal getDeliveryLatitude() {
        return deliveryLatitude;
    }

    public BigDecimal getDeliveryLongitude() {
        return deliveryLongitude;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public List<OrderItem> getItems() {
        return items;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
