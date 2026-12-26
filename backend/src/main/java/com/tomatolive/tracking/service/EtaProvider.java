package com.tomatolive.tracking.service;

import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.tracking.api.dto.EtaPayload;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Abstraction for delivery ETA calculation.
 * Default MVP implementation is {@link HaversineEtaProvider}.
 */
public interface EtaProvider {

    EtaPayload calculateEta(
            UUID orderId,
            OrderStatus status,
            BigDecimal restaurantLat,
            BigDecimal restaurantLng,
            BigDecimal deliveryLat,
            BigDecimal deliveryLng,
            BigDecimal riderLat,
            BigDecimal riderLng,
            boolean forceRecompute,
            Instant now
    );

    default void evictCache(UUID orderId) {
    }
}
