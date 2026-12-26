package com.tomatolive.order.service;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.OutboxEvent;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.dispatch.repository.OutboxEventRepository;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.api.dto.OrderResponse;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.OrderStatusHistory;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderStatusHistoryRepository;
import com.tomatolive.rider.api.dto.RiderOrderResponse;
import com.tomatolive.tracking.event.OrderStatusChangedEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class OrderStatusService {

    private static final int MAX_PAGE_SIZE = 50;

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final RestaurantProfileRepository restaurantProfileRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final UserRepository userRepository;
    private final DispatchJobRepository dispatchJobRepository;
    private final OutboxEventRepository outboxEventRepository;
    private ApplicationEventPublisher eventPublisher;

    public OrderStatusService(
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            RestaurantProfileRepository restaurantProfileRepository,
            RiderProfileRepository riderProfileRepository,
            UserRepository userRepository,
            DispatchJobRepository dispatchJobRepository,
            OutboxEventRepository outboxEventRepository
    ) {
        this.orderRepository = orderRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.restaurantProfileRepository = restaurantProfileRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.userRepository = userRepository;
        this.dispatchJobRepository = dispatchJobRepository;
        this.outboxEventRepository = outboxEventRepository;
    }

    @Autowired(required = false)
    public void setEventPublisher(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderResponse> listRestaurantOrders(
            UUID ownerUserId,
            OrderStatus status,
            PaymentStatus paymentStatus,
            int page,
            int size
    ) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        Page<Order> result = orderRepository.findRestaurantOrders(
                restaurant.getId(), status, paymentStatus, pageable
        );
        return new PageResponse<>(
                result.getContent().stream().map(OrderResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public OrderResponse getRestaurantOrder(UUID ownerUserId, UUID orderId) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        Order order = orderRepository.findWithDetailsById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));

        if (!order.getRestaurant().getId().equals(restaurant.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to view this order.");
        }
        return OrderResponse.from(order);
    }

    /**
     * Handles restaurant-permitted transitions strictly:
     *   PLACED -> ACCEPTED  (requires payment_status == PAID)
     *   ACCEPTED -> READY
     * Same-state repeats and all other transitions return 409 INVALID_ORDER_STATUS_TRANSITION.
     * Serializes with payment webhooks using PESSIMISTIC_WRITE row lock on orders.
     */
    @Transactional
    public OrderResponse updateStatusByRestaurant(UUID ownerUserId, UUID orderId, OrderStatus targetStatus) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        User ownerUser = userRepository.findById(ownerUserId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "User account no longer exists."));

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));

        if (!order.getRestaurant().getId().equals(restaurant.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to update this order.");
        }

        OrderStatus currentStatus = order.getStatus();
        boolean allowed = (currentStatus == OrderStatus.PLACED && targetStatus == OrderStatus.ACCEPTED)
                || (currentStatus == OrderStatus.ACCEPTED && targetStatus == OrderStatus.READY);

        if (!allowed) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_ORDER_STATUS_TRANSITION",
                    "Restaurant cannot transition order from " + currentStatus + " to " + targetStatus + ".");
        }

        if (targetStatus == OrderStatus.ACCEPTED) {
            order.ensurePaidBeforeAcceptance();
        }

        Instant now = Instant.now();
        order.transitionTo(targetStatus);
        if (targetStatus == OrderStatus.READY) {
            // Atomically enter dispatch SEARCHING state with generation=1 job and outbox event
            order.markDispatchSearching();
            orderRepository.saveAndFlush(order);
            if (dispatchJobRepository.findByOrderId(orderId).isEmpty()) {
                DispatchJob job = new DispatchJob(order, now);
                dispatchJobRepository.saveAndFlush(job);
                OutboxEvent event = OutboxEvent.orderReady(order.getId(), job.getGeneration(), now);
                outboxEventRepository.saveAndFlush(event);
            }
        } else {
            orderRepository.saveAndFlush(order);
        }

        statusHistoryRepository.saveAndFlush(new OrderStatusHistory(
                order,
                currentStatus,
                targetStatus,
                ownerUser,
                RoleName.RESTAURANT,
                now
        ));

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new OrderStatusChangedEvent(
                    order.getId(), targetStatus, order.getPaymentStatus(), order.getDispatchStatus(), now
            ));
        }

        Order updated = orderRepository.findWithDetailsById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));
        return OrderResponse.from(updated);
    }

    /**
     * Handles rider-permitted delivery transitions strictly:
     *   READY -> PICKED_UP       (active_capacity unchanged)
     *   PICKED_UP -> DELIVERED   (active_capacity decremented atomically)
     * Strict lock order: orders -> rider_profiles.
     */
    @Transactional
    public OrderResponse updateStatusByRider(UUID riderUserId, UUID orderId, OrderStatus targetStatus) {
        // Fetch ONLY the scalar UUID so RiderProfile never enters Hibernate's L1 cache before FOR UPDATE
        UUID riderProfileId = riderProfileRepository.findIdByUserId(riderUserId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND",
                        "No rider profile is linked to this account."));
        User riderUser = userRepository.findById(riderUserId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "User account no longer exists."));

        // Lock order step 1: orders
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));

        if (order.getRider() == null || !order.getRider().getId().equals(riderProfileId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You are not the assigned rider for this order.");
        }

        OrderStatus currentStatus = order.getStatus();
        boolean allowed = (currentStatus == OrderStatus.READY && targetStatus == OrderStatus.PICKED_UP)
                || (currentStatus == OrderStatus.PICKED_UP && targetStatus == OrderStatus.DELIVERED);

        if (!allowed) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_ORDER_STATUS_TRANSITION",
                    "Rider cannot transition order from " + currentStatus + " to " + targetStatus + ".");
        }

        if (targetStatus == OrderStatus.DELIVERED) {
            // Lock order step 2: rider_profiles (first load in this tx -> guaranteed fresh, zero lost updates)
            RiderProfile lockedRider = riderProfileRepository.findByIdForUpdate(riderProfileId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND",
                            "Rider profile not found."));
            lockedRider.releaseActiveCapacity();
            riderProfileRepository.saveAndFlush(lockedRider);
        }

        Instant now = Instant.now();
        order.transitionTo(targetStatus);
        orderRepository.saveAndFlush(order);

        statusHistoryRepository.saveAndFlush(new OrderStatusHistory(
                order,
                currentStatus,
                targetStatus,
                riderUser,
                RoleName.RIDER,
                now
        ));

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new OrderStatusChangedEvent(
                    order.getId(), targetStatus, order.getPaymentStatus(), order.getDispatchStatus(), now
            ));
        }

        Order updated = orderRepository.findWithDetailsById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));
        return OrderResponse.from(updated);
    }

    /**
     * Lists orders assigned to a rider using 2-step SQL pagination + single EntityGraph fetch
     * (zero N+1 queries, never exposes customer identity or contact PII).
     */
    @Transactional(readOnly = true)
    public PageResponse<RiderOrderResponse> listRiderOrders(
            AuthenticatedUser caller,
            UUID riderId,
            OrderStatus status,
            int page,
            int size
    ) {
        if (!caller.hasRole(RoleName.ADMIN)
                && !(caller.hasRole(RoleName.RIDER) && caller.riderId() != null && caller.riderId().equals(riderId))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to view this rider's orders.");
        }
        if (!riderProfileRepository.existsById(riderId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND", "Rider profile not found.");
        }

        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        Page<UUID> idPage = orderRepository.findRiderOrderIds(riderId, status, pageable);
        List<RiderOrderResponse> content = idPage.isEmpty()
                ? List.of()
                : orderRepository.findRiderOrdersWithDetailsByIds(idPage.getContent()).stream()
                        .map(RiderOrderResponse::from)
                        .toList();

        return new PageResponse<>(
                content,
                idPage.getNumber(),
                idPage.getSize(),
                idPage.getTotalElements(),
                idPage.getTotalPages()
        );
    }

    private RestaurantProfile requireOwnedRestaurant(UUID ownerUserId) {
        return restaurantProfileRepository.findByUserId(ownerUserId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND",
                        "No restaurant profile is linked to this account."));
    }
}
