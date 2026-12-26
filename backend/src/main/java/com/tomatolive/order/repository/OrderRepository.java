package com.tomatolive.order.repository;

import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    @EntityGraph(attributePaths = {"items", "customer", "restaurant", "rider"})
    Optional<Order> findWithDetailsById(UUID id);

    @EntityGraph(attributePaths = {"items", "customer", "restaurant", "rider"})
    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    @EntityGraph(attributePaths = {"items", "customer", "restaurant", "rider"})
    Page<Order> findByCustomerIdOrderByCreatedAtDesc(UUID customerId, Pageable pageable);

    @EntityGraph(attributePaths = {"items", "customer", "restaurant", "rider"})
    @Query("""
            SELECT o FROM Order o
            WHERE o.restaurant.id = :restaurantId
              AND (:status IS NULL OR o.status = :status)
              AND (:paymentStatus IS NULL OR o.paymentStatus = :paymentStatus)
            ORDER BY o.createdAt DESC
            """)
    Page<Order> findRestaurantOrders(
            @Param("restaurantId") UUID restaurantId,
            @Param("status") OrderStatus status,
            @Param("paymentStatus") PaymentStatus paymentStatus,
            Pageable pageable
    );

    @Query("""
            SELECT o.id FROM Order o
            WHERE o.rider.id = :riderId
              AND (:status IS NULL OR o.status = :status)
            ORDER BY o.createdAt DESC
            """)
    Page<UUID> findRiderOrderIds(
            @Param("riderId") UUID riderId,
            @Param("status") OrderStatus status,
            Pageable pageable
    );

    @EntityGraph(attributePaths = {"items", "restaurant"})
    @Query("""
            SELECT DISTINCT o FROM Order o
            WHERE o.id IN :ids
            ORDER BY o.createdAt DESC
            """)
    List<Order> findRiderOrdersWithDetailsByIds(@Param("ids") Collection<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Lightweight Phase A dispatch lookup fetching only status, assigned rider ID,
     * and restaurant pickup coordinates (no items/customer/rider entity-graph fetch).
     */
    @Query("""
            SELECT o.status AS status,
                   o.rider.id AS riderId,
                   r.latitude AS restaurantLatitude,
                   r.longitude AS restaurantLongitude
            FROM Order o
            JOIN o.restaurant r
            WHERE o.id = :id
            """)
    Optional<OrderDispatchTarget> findDispatchTargetById(@Param("id") UUID id);

    interface OrderDispatchTarget {
        OrderStatus getStatus();
        UUID getRiderId();
        BigDecimal getRestaurantLatitude();
        BigDecimal getRestaurantLongitude();
    }

    /**
     * Minimal ownership check before opening SSE or subscribing to Redis.
     */
    @Query("""
            SELECT o.id AS orderId,
                   c.user.id AS customerUserId
            FROM Order o
            JOIN o.customer c
            WHERE o.id = :id
            """)
    Optional<OrderOwnerProjection> findOrderOwnerById(@Param("id") UUID id);

    interface OrderOwnerProjection {
        UUID getOrderId();
        UUID getCustomerUserId();
    }

    /**
     * Single atomic LEFT JOIN query reading order + restaurant + assigned rider state
     * under PostgreSQL READ_COMMITTED so all joined fields come from one statement snapshot.
     */
    @Query("""
            SELECT o.id AS orderId,
                   c.user.id AS customerUserId,
                   o.status AS status,
                   o.paymentStatus AS paymentStatus,
                   o.dispatchStatus AS dispatchStatus,
                   o.updatedAt AS updatedAt,
                   rest.id AS restaurantId,
                   rest.latitude AS restaurantLat,
                   rest.longitude AS restaurantLng,
                   o.deliveryLatitude AS deliveryLat,
                   o.deliveryLongitude AS deliveryLng,
                   rider.id AS riderId,
                   rider.online AS riderOnline,
                   rider.lastLatitude AS riderLat,
                   rider.lastLongitude AS riderLng,
                   rider.lastLocationAt AS riderLocationAt
            FROM Order o
            JOIN o.customer c
            JOIN o.restaurant rest
            LEFT JOIN o.rider rider
            WHERE o.id = :id
            """)
    Optional<OrderTrackingSnapshotRow> findTrackingSnapshotById(@Param("id") UUID id);

    /**
     * Batched resync query for open SSE connections during degraded Redis mode only.
     */
    @Query("""
            SELECT o.id AS orderId,
                   c.user.id AS customerUserId,
                   o.status AS status,
                   o.paymentStatus AS paymentStatus,
                   o.dispatchStatus AS dispatchStatus,
                   o.updatedAt AS updatedAt,
                   rest.id AS restaurantId,
                   rest.latitude AS restaurantLat,
                   rest.longitude AS restaurantLng,
                   o.deliveryLatitude AS deliveryLat,
                   o.deliveryLongitude AS deliveryLng,
                   rider.id AS riderId,
                   rider.online AS riderOnline,
                   rider.lastLatitude AS riderLat,
                   rider.lastLongitude AS riderLng,
                   rider.lastLocationAt AS riderLocationAt
            FROM Order o
            JOIN o.customer c
            JOIN o.restaurant rest
            LEFT JOIN o.rider rider
            WHERE o.id IN :ids
            """)
    List<OrderTrackingSnapshotRow> findTrackingSnapshotsByIds(@Param("ids") Collection<UUID> ids);

    /**
     * Active assigned orders for a rider (used for live location and offline SSE updates).
     */
    @Query("""
            SELECT o.id AS orderId,
                   o.status AS status,
                   rest.latitude AS restaurantLat,
                   rest.longitude AS restaurantLng,
                   o.deliveryLatitude AS deliveryLat,
                   o.deliveryLongitude AS deliveryLng
            FROM Order o
            JOIN o.restaurant rest
            WHERE o.rider.id = :riderId
              AND o.status IN ('READY', 'PICKED_UP')
            """)
    List<ActiveRiderOrderRow> findActiveOrdersByRiderId(@Param("riderId") UUID riderId);

    @Query("""
            SELECT o.id AS orderId,
                   o.rider.id AS riderId,
                   o.status AS status,
                   rest.latitude AS restaurantLat,
                   rest.longitude AS restaurantLng,
                   o.deliveryLatitude AS deliveryLat,
                   o.deliveryLongitude AS deliveryLng
            FROM Order o
            JOIN o.restaurant rest
            WHERE o.rider.id IN :riderIds
              AND o.status IN ('READY', 'PICKED_UP')
            """)
    List<ActiveRiderOrderRow> findActiveOrdersByRiderIds(@Param("riderIds") Collection<UUID> riderIds);

    interface OrderTrackingSnapshotRow {
        UUID getOrderId();
        UUID getCustomerUserId();
        OrderStatus getStatus();
        PaymentStatus getPaymentStatus();
        DispatchStatus getDispatchStatus();
        Instant getUpdatedAt();
        UUID getRestaurantId();
        BigDecimal getRestaurantLat();
        BigDecimal getRestaurantLng();
        BigDecimal getDeliveryLat();
        BigDecimal getDeliveryLng();
        UUID getRiderId();
        Boolean getRiderOnline();
        BigDecimal getRiderLat();
        BigDecimal getRiderLng();
        Instant getRiderLocationAt();
    }

    interface ActiveRiderOrderRow {
        UUID getOrderId();
        UUID getRiderId();
        OrderStatus getStatus();
        BigDecimal getRestaurantLat();
        BigDecimal getRestaurantLng();
        BigDecimal getDeliveryLat();
        BigDecimal getDeliveryLng();
    }

    /**
     * Lightweight summary projection used by AI support to resolve active vs. recent orders
     * without loading full order-item entity graphs.
     */
    @Query("""
            SELECT o.id AS orderId,
                   o.status AS status,
                   o.paymentStatus AS paymentStatus,
                   o.createdAt AS createdAt,
                   o.updatedAt AS updatedAt
            FROM Order o
            WHERE o.customer.id = :customerId
              AND o.status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP')
            ORDER BY o.createdAt DESC
            """)
    List<CustomerOrderSummaryRow> findActiveOrderSummariesByCustomerId(@Param("customerId") UUID customerId);

    @Query("""
            SELECT o.id AS orderId,
                   o.status AS status,
                   o.paymentStatus AS paymentStatus,
                   o.createdAt AS createdAt,
                   o.updatedAt AS updatedAt
            FROM Order o
            WHERE o.customer.id = :customerId
            ORDER BY o.createdAt DESC
            """)
    List<CustomerOrderSummaryRow> findRecentOrderSummariesByCustomerId(
            @Param("customerId") UUID customerId,
            Pageable pageable
    );

    interface CustomerOrderSummaryRow {
        UUID getOrderId();
        OrderStatus getStatus();
        PaymentStatus getPaymentStatus();
        Instant getCreatedAt();
        Instant getUpdatedAt();
    }
}
