package com.tomatolive.tracking.service;

import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.tracking.api.dto.EtaPayload;
import com.tomatolive.tracking.config.TrackingProperties;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deterministic great-circle ETA calculator with fixed urban road factor and speed.
 *
 * Known MVP limitations (vs. road-network APIs like Google Routes API):
 *   - Uses straight-line Haversine distance * fixed roadFactor (default 1.3x), so one-way streets,
 *     U-turns, bridges, and detours can diverge significantly (real ratios may reach 1.6x–2.5x).
 *   - Uses static avgSpeedKmh (default 25 km/h) with no live traffic, rain, or incident awareness.
 *   - Uses fixed prep/pickup buffers instead of historical restaurant prep or parking delays.
 *   - Produces scalar ETA only (no turn-by-turn road polyline).
 *
 * Throttles recomputation on GPS updates to >= etaMinMoveMeters (100m) OR >= etaMinIntervalSeconds (15s).
 */
@Service
public class HaversineEtaProvider implements EtaProvider {

    public static final String SOURCE = "HAVERSINE";
    private static final double EARTH_RADIUS_KM = 6371.0088;

    private final TrackingProperties properties;
    private final ConcurrentHashMap<UUID, CachedEta> cache = new ConcurrentHashMap<>();

    public HaversineEtaProvider(TrackingProperties properties) {
        this.properties = properties;
    }

    @Override
    public EtaPayload calculateEta(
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
    ) {
        if (status.isTerminal()) {
            cache.remove(orderId);
            return new EtaPayload(0L, 0L, SOURCE, now);
        }

        if (deliveryLat == null || deliveryLng == null || restaurantLat == null || restaurantLng == null) {
            return null;
        }

        boolean hasRiderCoords = riderLat != null && riderLng != null;
        if (!forceRecompute && hasRiderCoords) {
            CachedEta existing = cache.get(orderId);
            if (existing != null && existing.status() == status && existing.riderLat() != null && existing.riderLng() != null) {
                long elapsedSec = Math.max(0L, Duration.between(existing.payload().calculatedAt(), now).toSeconds());
                double movedMeters = haversineKm(
                        existing.riderLat().doubleValue(),
                        existing.riderLng().doubleValue(),
                        riderLat.doubleValue(),
                        riderLng.doubleValue()
                ) * 1000.0;
                if (elapsedSec < properties.etaMinIntervalSeconds() && movedMeters < properties.etaMinMoveMeters()) {
                    return existing.payload();
                }
            }
        }

        long seconds = computeEtaSeconds(
                status,
                restaurantLat.doubleValue(),
                restaurantLng.doubleValue(),
                deliveryLat.doubleValue(),
                deliveryLng.doubleValue(),
                hasRiderCoords ? riderLat.doubleValue() : null,
                hasRiderCoords ? riderLng.doubleValue() : null
        );
        long minutes = Math.max(1L, (seconds + 59L) / 60L);
        EtaPayload payload = new EtaPayload(seconds, minutes, SOURCE, now);
        cache.put(orderId, new CachedEta(status, riderLat, riderLng, payload));
        return payload;
    }

    @Override
    public void evictCache(UUID orderId) {
        cache.remove(orderId);
    }

    private long computeEtaSeconds(
            OrderStatus status,
            double restLat,
            double restLng,
            double delLat,
            double delLng,
            Double riderLat,
            Double riderLng
    ) {
        double restToDeliverySec = travelSeconds(haversineKm(restLat, restLng, delLat, delLng));

        return switch (status) {
            case PLACED, ACCEPTED -> Math.max(60L, properties.prepBufferSeconds() + Math.round(restToDeliverySec));
            case READY -> {
                if (riderLat != null && riderLng != null) {
                    double riderToRestSec = travelSeconds(haversineKm(riderLat, riderLng, restLat, restLng));
                    yield Math.max(60L, Math.round(riderToRestSec) + properties.pickupBufferSeconds() + Math.round(restToDeliverySec));
                }
                yield Math.max(60L, properties.searchBufferSeconds() + Math.round(restToDeliverySec));
            }
            case PICKED_UP -> {
                if (riderLat != null && riderLng != null) {
                    yield Math.max(60L, Math.round(travelSeconds(haversineKm(riderLat, riderLng, delLat, delLng))));
                }
                yield Math.max(60L, Math.round(restToDeliverySec));
            }
            case DELIVERED, CANCELLED -> 0L;
        };
    }

    private double travelSeconds(double straightLineKm) {
        double roadKm = straightLineKm * properties.resolvedRoadFactor();
        double speedKmPerSec = properties.resolvedAvgSpeedKmh() / 3600.0;
        return Math.ceil(roadKm / speedKmPerSec);
    }

    static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2.0) * Math.sin(dLng / 2.0);
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
        return EARTH_RADIUS_KM * c;
    }

    private record CachedEta(OrderStatus status, BigDecimal riderLat, BigDecimal riderLng, EtaPayload payload) {
    }
}
