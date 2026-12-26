package com.tomatolive.order.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.domain.DeliveryOffer;
import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.repository.DeliveryOfferRepository;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.api.dto.OrderCancellationResponse;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.OrderStatusHistory;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderStatusHistoryRepository;
import com.tomatolive.tracking.event.OrderStatusChangedEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Atomic, deadlock-free order cancellation following the strict global lock order:
 *   1. orders (PESSIMISTIC_WRITE)
 *   2. rider_profiles (PESSIMISTIC_WRITE, sorted ascending by UUID)
 *   3. delivery_offers (PESSIMISTIC_WRITE)
 *
 * Rules:
 * - CUSTOMER (order owner): allowed for PLACED or ACCEPTED only.
 * - RESTAURANT (order's restaurant owner): allowed for PLACED, ACCEPTED, or READY (before pickup).
 * - ADMIN: allowed for PLACED, ACCEPTED, or READY (before pickup).
 * - RIDER: forbidden (403).
 * - PICKED_UP / DELIVERED: rejected with 409 ORDER_CANNOT_BE_CANCELLED.
 * - Already CANCELLED: rejected with 409 INVALID_ORDER_STATUS_TRANSITION.
 * - Never fakes a refund: PAID orders keep payment_status = PAID and return refundStatus = MANUAL_REVIEW_REQUIRED.
 */
@Service
public class OrderCancellationService {

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final CustomerProfileRepository customerProfileRepository;
    private final RestaurantProfileRepository restaurantProfileRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final UserRepository userRepository;
    private final DispatchJobRepository dispatchJobRepository;
    private final DeliveryOfferRepository deliveryOfferRepository;
    private ApplicationEventPublisher eventPublisher;

    public OrderCancellationService(
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            CustomerProfileRepository customerProfileRepository,
            RestaurantProfileRepository restaurantProfileRepository,
            RiderProfileRepository riderProfileRepository,
            UserRepository userRepository,
            DispatchJobRepository dispatchJobRepository,
            DeliveryOfferRepository deliveryOfferRepository
    ) {
        this.orderRepository = orderRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.customerProfileRepository = customerProfileRepository;
        this.restaurantProfileRepository = restaurantProfileRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.userRepository = userRepository;
        this.dispatchJobRepository = dispatchJobRepository;
        this.deliveryOfferRepository = deliveryOfferRepository;
    }

    @Autowired(required = false)
    public void setEventPublisher(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public OrderCancellationResponse cancelOrder(AuthenticatedUser caller, UUID orderId, String rawReason) {
        boolean isAdmin = caller.hasRole(RoleName.ADMIN);
        boolean isRestaurant = caller.hasRole(RoleName.RESTAURANT);
        boolean isCustomer = caller.hasRole(RoleName.CUSTOMER);

        if (!isAdmin && !isRestaurant && !isCustomer) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Only CUSTOMER, RESTAURANT, or ADMIN accounts may cancel orders.");
        }

        User actorUser = userRepository.findById(caller.userId())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "User account no longer exists."));

        // Lock order step 1: orders
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));

        // Resolve acting role + ownership (single user may hold multiple roles)
        RoleName actingRole = resolveAuthorizedRole(caller, order, isAdmin, isRestaurant, isCustomer);

        OrderStatus currentStatus = order.getStatus();
        if (currentStatus == OrderStatus.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_ORDER_STATUS_TRANSITION",
                    "Order is already cancelled.");
        }
        if (currentStatus == OrderStatus.PICKED_UP || currentStatus == OrderStatus.DELIVERED) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_CANNOT_BE_CANCELLED",
                    "Order cannot be cancelled after pickup or delivery.");
        }
        if (actingRole == RoleName.CUSTOMER && currentStatus == OrderStatus.READY) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_CANNOT_BE_CANCELLED",
                    "Customers cannot cancel an order once it is READY for pickup.");
        }

        // Collect all affected rider UUIDs before locking to preserve strict lock order:
        // orders -> rider_profiles (ascending UUID) -> delivery_offers
        Set<UUID> riderIdsToLock = new TreeSet<>(deliveryOfferRepository.findActiveRiderIdsByOrderId(orderId));
        UUID assignedRiderId = order.getRider() != null ? order.getRider().getId() : null;
        if (assignedRiderId != null) {
            riderIdsToLock.add(assignedRiderId);
        }

        Map<UUID, RiderProfile> lockedRiders = new HashMap<>();
        if (!riderIdsToLock.isEmpty()) {
            // Lock order step 2: rider_profiles (ascending UUID order)
            for (RiderProfile rider : riderProfileRepository.findByIdsForUpdateSorted(riderIdsToLock)) {
                lockedRiders.put(rider.getId(), rider);
            }
        }

        Instant now = Instant.now();
        int releasedPendingOffers = 0;
        Set<UUID> activeReleasedRiders = new HashSet<>();

        // Lock order step 3: delivery_offers
        List<DeliveryOffer> activeOffers = deliveryOfferRepository.findActiveByOrderIdForUpdate(orderId);
        for (DeliveryOffer offer : activeOffers) {
            UUID riderId = offer.getRider().getId();
            RiderProfile lockedRider = lockedRiders.get(riderId);
            if (offer.getStatus() == DeliveryOfferStatus.PENDING) {
                offer.cancel(now);
                if (lockedRider != null && lockedRider.getReservedCapacity() > 0) {
                    lockedRider.releaseReservedCapacity();
                }
                releasedPendingOffers += 1;
            } else if (offer.getStatus() == DeliveryOfferStatus.ACCEPTED) {
                offer.cancel(now);
                if (lockedRider != null && activeReleasedRiders.add(riderId) && lockedRider.getActiveCapacity() > 0) {
                    lockedRider.releaseActiveCapacity();
                }
            }
        }
        if (!activeOffers.isEmpty()) {
            deliveryOfferRepository.saveAllAndFlush(activeOffers);
        }

        // Also handle assigned rider on order if no ACCEPTED offer row matched
        boolean releasedAssignedRider = false;
        if (assignedRiderId != null) {
            RiderProfile assignedLocked = lockedRiders.get(assignedRiderId);
            if (assignedLocked != null && activeReleasedRiders.add(assignedRiderId) && assignedLocked.getActiveCapacity() > 0) {
                assignedLocked.releaseActiveCapacity();
            }
            order.clearAssignedRider();
            releasedAssignedRider = true;
        }
        if (!lockedRiders.isEmpty()) {
            riderProfileRepository.saveAllAndFlush(lockedRiders.values());
        }

        // Cancel dispatch job (bumps generation to fence out in-flight stream events)
        dispatchJobRepository.findByOrderId(orderId).ifPresent((DispatchJob job) -> {
            job.cancel(now);
            dispatchJobRepository.saveAndFlush(job);
        });

        order.cancel(actorUser, actingRole, rawReason, now);
        orderRepository.saveAndFlush(order);

        statusHistoryRepository.saveAndFlush(new OrderStatusHistory(
                order,
                currentStatus,
                OrderStatus.CANCELLED,
                actorUser,
                actingRole,
                now
        ));

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new OrderStatusChangedEvent(
                    order.getId(), OrderStatus.CANCELLED, order.getPaymentStatus(), order.getDispatchStatus(), now
            ));
        }

        String refundStatus = order.getPaymentStatus() == PaymentStatus.PAID
                ? OrderCancellationResponse.REFUND_MANUAL_REVIEW
                : OrderCancellationResponse.REFUND_NOT_REQUIRED;
        String refundNote = order.getPaymentStatus() == PaymentStatus.PAID
                ? "Payment was captured (PAID). No automated refund has been issued; manual refund review is required."
                : "No captured payment exists; no refund is required.";

        return new OrderCancellationResponse(
                order.getId(),
                order.getStatus(),
                order.getPaymentStatus(),
                order.getDispatchStatus(),
                order.getTotalAmount(),
                order.getTotalAmount(),
                order.getCurrency(),
                order.getCancelledAt(),
                order.getCancelledByRole(),
                order.getCancellationReason(),
                refundStatus,
                refundNote,
                releasedPendingOffers,
                releasedAssignedRider
        );
    }

    private RoleName resolveAuthorizedRole(
            AuthenticatedUser caller,
            Order order,
            boolean isAdmin,
            boolean isRestaurant,
            boolean isCustomer
    ) {
        if (isAdmin) {
            return RoleName.ADMIN;
        }
        if (isRestaurant) {
            RestaurantProfile restaurant = restaurantProfileRepository.findByUserId(caller.userId()).orElse(null);
            if (restaurant != null && order.getRestaurant().getId().equals(restaurant.getId())) {
                return RoleName.RESTAURANT;
            }
        }
        if (isCustomer) {
            CustomerProfile customer = customerProfileRepository.findByUserId(caller.userId()).orElse(null);
            if (customer != null && order.getCustomer().getId().equals(customer.getId())) {
                return RoleName.CUSTOMER;
            }
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                "You do not have permission to cancel this order.");
    }
}
