package com.tomatolive.rider.api.dto;

import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.order.api.dto.OrderItemResponse;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Assigned order summary for a delivery partner.
 * Intentionally omits customer IDs, emails, and phone numbers.
 */
public record RiderOrderResponse(
        UUID id,
        OrderStatus status,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        String currency,
        BigDecimal totalAmount,
        String restaurantName,
        String restaurantAddress,
        BigDecimal restaurantLatitude,
        BigDecimal restaurantLongitude,
        String deliveryAddress,
        BigDecimal deliveryLatitude,
        BigDecimal deliveryLongitude,
        List<OrderItemResponse> items,
        Instant createdAt,
        Instant updatedAt
) {
    public static RiderOrderResponse from(Order order) {
        RestaurantProfile restaurant = order.getRestaurant();
        return new RiderOrderResponse(
                order.getId(),
                order.getStatus(),
                order.getPaymentStatus(),
                order.getDispatchStatus(),
                order.getCurrency(),
                order.getTotalAmount(),
                restaurant.getRestaurantName(),
                restaurant.getAddressLine(),
                restaurant.getLatitude(),
                restaurant.getLongitude(),
                order.getDeliveryAddress(),
                order.getDeliveryLatitude(),
                order.getDeliveryLongitude(),
                order.getItems().stream().map(OrderItemResponse::from).toList(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }
}
