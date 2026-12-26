package com.tomatolive.order.service;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.order.api.dto.CreateOrderRequest;
import com.tomatolive.order.api.dto.OrderResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Orchestrates order creation without holding an open DB transaction across unique-conflict recovery.
 */
@Service
public class OrderService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private final OrderTransactionalService txService;

    public OrderService(OrderTransactionalService txService) {
        this.txService = txService;
    }

    public OrderCreationResult createOrder(UUID userId, String rawIdempotencyKey, CreateOrderRequest request) {
        String idempotencyKey = normalizeIdempotencyKey(rawIdempotencyKey);
        validateNoDuplicateMenuItems(request);

        OrderTransactionalService.CustomerContext customer = txService.requireVerifiedCustomer(userId);

        String resolvedAddress = resolveDeliveryAddress(request.deliveryAddress(), customer.defaultAddress());
        BigDecimal[] coords = resolveDeliveryCoordinates(
                request.deliveryLatitude(),
                request.deliveryLongitude(),
                customer.defaultLatitude(),
                customer.defaultLongitude()
        );
        BigDecimal resolvedLat = coords[0];
        BigDecimal resolvedLng = coords[1];

        String requestHash = OrderRequestHasher.hash(
                request.restaurantId(),
                request.items(),
                resolvedAddress,
                resolvedLat,
                resolvedLng
        );

        Optional<OrderTransactionalService.ExistingOrder> existing =
                txService.findExistingByIdempotencyKey(customer.customerId(), idempotencyKey);
        if (existing.isPresent()) {
            return resolveReplay(existing.get(), requestHash);
        }

        try {
            OrderResponse created = txService.insertNewOrder(
                    customer.customerId(),
                    request,
                    resolvedAddress,
                    resolvedLat,
                    resolvedLng,
                    idempotencyKey,
                    requestHash
            );
            return new OrderCreationResult(created, false);
        } catch (DataIntegrityViolationException ex) {
            if (!isIdempotencyViolation(ex)) {
                throw ex;
            }
            // Fresh read-only transaction after losing a concurrent insert race
            OrderTransactionalService.ExistingOrder winner = txService
                    .findExistingByIdempotencyKey(customer.customerId(), idempotencyKey)
                    .orElseThrow(() -> ex);
            return resolveReplay(winner, requestHash);
        }
    }

    public PageResponse<OrderResponse> listMyOrders(UUID userId, int page, int size) {
        return txService.listCustomerOrders(userId, page, size);
    }

    public OrderResponse getMyOrder(UUID userId, UUID orderId) {
        return txService.getCustomerOrder(userId, orderId);
    }

    private OrderCreationResult resolveReplay(OrderTransactionalService.ExistingOrder existing, String requestHash) {
        if (!existing.requestHash().equals(requestHash)) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT",
                    "This Idempotency-Key was already used with a different order request.");
        }
        return new OrderCreationResult(existing.response(), true);
    }

    private String normalizeIdempotencyKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key header must not be blank.");
        }
        String trimmed = rawKey.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key header must be at most " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters.");
        }
        return trimmed;
    }

    private void validateNoDuplicateMenuItems(CreateOrderRequest request) {
        Set<UUID> seen = new HashSet<>();
        for (CreateOrderRequest.OrderItemInput item : request.items()) {
            if (!seen.add(item.menuItemId())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "DUPLICATE_ORDER_ITEM",
                        "Duplicate menuItemId '" + item.menuItemId() + "' is not allowed in a single order.");
            }
        }
    }

    private String resolveDeliveryAddress(String requestAddress, String defaultAddress) {
        if (requestAddress != null && !requestAddress.isBlank()) {
            return requestAddress.trim();
        }
        if (defaultAddress != null && !defaultAddress.isBlank()) {
            return defaultAddress.trim();
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "DELIVERY_ADDRESS_REQUIRED",
                "Delivery address is required.");
    }

    private BigDecimal[] resolveDeliveryCoordinates(
            BigDecimal reqLat,
            BigDecimal reqLng,
            BigDecimal defaultLat,
            BigDecimal defaultLng
    ) {
        if ((reqLat == null) != (reqLng == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DELIVERY_COORDINATES",
                    "deliveryLatitude and deliveryLongitude must both be provided together.");
        }
        if (reqLat != null) {
            return new BigDecimal[]{
                    reqLat.setScale(6, RoundingMode.HALF_UP),
                    reqLng.setScale(6, RoundingMode.HALF_UP)
            };
        }
        if (defaultLat != null && defaultLng != null) {
            return new BigDecimal[]{
                    defaultLat.setScale(6, RoundingMode.HALF_UP),
                    defaultLng.setScale(6, RoundingMode.HALF_UP)
            };
        }
        return new BigDecimal[]{null, null};
    }

    private boolean isIdempotencyViolation(DataIntegrityViolationException ex) {
        Throwable cause = ex.getMostSpecificCause();
        return cause != null && cause.getMessage() != null
                && cause.getMessage().contains("uq_orders_customer_idempotency_key");
    }
}
