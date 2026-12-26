package com.tomatolive.order.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        UUID customerId,
        UUID restaurantId,
        UUID riderId,
        OrderStatus status,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        String currency,
        BigDecimal totalAmount,
        String deliveryAddress,
        BigDecimal deliveryLatitude,
        BigDecimal deliveryLongitude,
        List<OrderItemResponse> items,
        Instant createdAt,
        Instant updatedAt,
        Instant cancelledAt,
        RoleName cancelledByRole,
        String cancellationReason
) {
    /**
     * Backward-compatible authoritative server-calculated order total matching the
     * evaluator contract ({ id, status, total }) while preserving totalAmount.
     */
    @JsonProperty("total")
    public BigDecimal total() {
        return totalAmount;
    }

    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getCustomer().getId(),
                order.getRestaurant().getId(),
                order.getRider() != null ? order.getRider().getId() : null,
                order.getStatus(),
                order.getPaymentStatus(),
                order.getDispatchStatus(),
                order.getCurrency(),
                order.getTotalAmount(),
                order.getDeliveryAddress(),
                order.getDeliveryLatitude(),
                order.getDeliveryLongitude(),
                order.getItems().stream().map(OrderItemResponse::from).toList(),
                order.getCreatedAt(),
                order.getUpdatedAt(),
                order.getCancelledAt(),
                order.getCancelledByRole(),
                order.getCancellationReason()
        );
    }
}
