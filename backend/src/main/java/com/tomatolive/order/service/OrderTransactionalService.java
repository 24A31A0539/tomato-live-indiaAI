package com.tomatolive.order.service;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.catalog.domain.MenuItem;
import com.tomatolive.catalog.repository.MenuItemRepository;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.order.api.dto.CreateOrderRequest;
import com.tomatolive.order.api.dto.OrderResponse;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderItem;
import com.tomatolive.order.repository.OrderRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Holds short, isolated database transactions so {@link OrderService} can recover cleanly
 * from concurrent unique-key violations in a fresh read-only transaction.
 */
@Service
public class OrderTransactionalService {

    private static final int MAX_PAGE_SIZE = 50;

    private final UserRepository userRepository;
    private final CustomerProfileRepository customerProfileRepository;
    private final RestaurantProfileRepository restaurantProfileRepository;
    private final MenuItemRepository menuItemRepository;
    private final OrderRepository orderRepository;

    public OrderTransactionalService(
            UserRepository userRepository,
            CustomerProfileRepository customerProfileRepository,
            RestaurantProfileRepository restaurantProfileRepository,
            MenuItemRepository menuItemRepository,
            OrderRepository orderRepository
    ) {
        this.userRepository = userRepository;
        this.customerProfileRepository = customerProfileRepository;
        this.restaurantProfileRepository = restaurantProfileRepository;
        this.menuItemRepository = menuItemRepository;
        this.orderRepository = orderRepository;
    }

    public record CustomerContext(
            UUID customerId,
            String defaultAddress,
            BigDecimal defaultLatitude,
            BigDecimal defaultLongitude
    ) {
    }

    public record ExistingOrder(
            String requestHash,
            OrderResponse response
    ) {
    }

    @Transactional(readOnly = true)
    public CustomerContext requireVerifiedCustomer(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "User account no longer exists."));

        if (user.getStatus() != UserStatus.ACTIVE || !user.isEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_VERIFICATION_REQUIRED",
                    "Please verify your email address before placing an order.");
        }

        CustomerProfile profile = customerProfileRepository.findByUserId(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_PROFILE_NOT_FOUND",
                        "No customer profile is linked to this account."));

        return new CustomerContext(
                profile.getId(),
                profile.getDefaultAddress(),
                profile.getDefaultLatitude(),
                profile.getDefaultLongitude()
        );
    }

    @Transactional(readOnly = true)
    public Optional<ExistingOrder> findExistingByIdempotencyKey(UUID customerId, String idempotencyKey) {
        return orderRepository.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                .map(order -> new ExistingOrder(order.getRequestHash(), OrderResponse.from(order)));
    }

    @Transactional
    public OrderResponse insertNewOrder(
            UUID customerId,
            CreateOrderRequest request,
            String deliveryAddress,
            BigDecimal deliveryLatitude,
            BigDecimal deliveryLongitude,
            String idempotencyKey,
            String requestHash
    ) {
        CustomerProfile customer = customerProfileRepository.findById(customerId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_PROFILE_NOT_FOUND",
                        "No customer profile is linked to this account."));

        RestaurantProfile restaurant = restaurantProfileRepository
                .findPublicById(request.restaurantId(), UserStatus.SUSPENDED, RoleName.RESTAURANT)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND",
                        "Restaurant not found."));

        if (!restaurant.isOpen()) {
            throw new ApiException(HttpStatus.CONFLICT, "RESTAURANT_CLOSED",
                    "This restaurant is currently closed.");
        }

        List<UUID> itemIds = request.items().stream()
                .map(CreateOrderRequest.OrderItemInput::menuItemId)
                .toList();

        Map<UUID, MenuItem> menuItemsById = new HashMap<>();
        for (MenuItem menuItem : menuItemRepository.findAllById(itemIds)) {
            menuItemsById.put(menuItem.getId(), menuItem);
        }

        String currency = null;
        BigDecimal totalAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        List<OrderItem> snapshots = new java.util.ArrayList<>(request.items().size());

        for (CreateOrderRequest.OrderItemInput input : request.items()) {
            MenuItem menuItem = menuItemsById.get(input.menuItemId());
            if (menuItem == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, "MENU_ITEM_NOT_FOUND",
                        "Menu item '" + input.menuItemId() + "' was not found.");
            }
            if (!menuItem.getRestaurant().getId().equals(restaurant.getId())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "ITEM_WRONG_RESTAURANT",
                        "Menu item '" + input.menuItemId() + "' does not belong to the selected restaurant.");
            }
            if (!menuItem.isAvailable()) {
                throw new ApiException(HttpStatus.CONFLICT, "MENU_ITEM_UNAVAILABLE",
                        "Menu item '" + menuItem.getName() + "' is currently unavailable.");
            }
            if (currency == null) {
                currency = menuItem.getCurrency();
            } else if (!currency.equals(menuItem.getCurrency())) {
                throw new ApiException(HttpStatus.CONFLICT, "CURRENCY_MISMATCH",
                        "All items in an order must share the same currency.");
            }

            OrderItem snapshot = new OrderItem(
                    menuItem.getId(),
                    menuItem.getName(),
                    menuItem.getPrice(),
                    input.quantity()
            );
            snapshots.add(snapshot);
            totalAmount = totalAmount.add(snapshot.getLineTotal()).setScale(2, RoundingMode.HALF_UP);
        }

        Order order = new Order(
                customer,
                restaurant,
                currency,
                totalAmount,
                deliveryAddress,
                deliveryLatitude,
                deliveryLongitude,
                idempotencyKey,
                requestHash
        );
        for (OrderItem snapshot : snapshots) {
            order.addItem(snapshot);
        }

        Order saved = orderRepository.saveAndFlush(order);
        return OrderResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderResponse> listCustomerOrders(UUID userId, int page, int size) {
        CustomerProfile customer = customerProfileRepository.findByUserId(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_PROFILE_NOT_FOUND",
                        "No customer profile is linked to this account."));

        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        Page<Order> result = orderRepository.findByCustomerIdOrderByCreatedAtDesc(customer.getId(), pageable);
        return new PageResponse<>(
                result.getContent().stream().map(OrderResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public OrderResponse getCustomerOrder(UUID userId, UUID orderId) {
        CustomerProfile customer = customerProfileRepository.findByUserId(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_PROFILE_NOT_FOUND",
                        "No customer profile is linked to this account."));

        Order order = orderRepository.findWithDetailsById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND",
                        "Order not found."));

        if (!order.getCustomer().getId().equals(customer.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to view this order.");
        }

        return OrderResponse.from(order);
    }
}
