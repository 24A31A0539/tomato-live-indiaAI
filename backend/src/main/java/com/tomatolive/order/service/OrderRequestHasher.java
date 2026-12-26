package com.tomatolive.order.service;

import com.tomatolive.order.api.dto.CreateOrderRequest;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Produces a deterministic SHA-256 fingerprint for an order request.
 * Item pairs are sorted by menuItemId so equivalent item orderings yield the same hash.
 */
public final class OrderRequestHasher {

    private OrderRequestHasher() {
    }

    public static String hash(
            UUID restaurantId,
            List<CreateOrderRequest.OrderItemInput> items,
            String resolvedDeliveryAddress,
            BigDecimal resolvedLatitude,
            BigDecimal resolvedLongitude
    ) {
        StringBuilder canonical = new StringBuilder();
        canonical.append("restaurantId=").append(restaurantId).append(';');
        canonical.append("deliveryAddress=").append(resolvedDeliveryAddress.trim()).append(';');
        canonical.append("deliveryLatitude=").append(formatCoord(resolvedLatitude)).append(';');
        canonical.append("deliveryLongitude=").append(formatCoord(resolvedLongitude)).append(';');
        canonical.append("items=");

        List<CreateOrderRequest.OrderItemInput> sorted = items.stream()
                .sorted(Comparator.comparing(i -> i.menuItemId().toString()))
                .toList();

        for (int i = 0; i < sorted.size(); i++) {
            if (i > 0) {
                canonical.append(',');
            }
            CreateOrderRequest.OrderItemInput item = sorted.get(i);
            canonical.append(item.menuItemId()).append(':').append(item.quantity());
        }

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private static String formatCoord(BigDecimal value) {
        return value == null ? "NULL" : value.setScale(6, RoundingMode.HALF_UP).toPlainString();
    }
}
