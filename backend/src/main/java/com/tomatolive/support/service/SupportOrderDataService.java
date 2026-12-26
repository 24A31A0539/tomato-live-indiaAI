package com.tomatolive.support.service;

import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.rider.service.RiderGeoStore;
import com.tomatolive.support.config.SupportProperties;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import com.tomatolive.tracking.api.dto.EtaPayload;
import com.tomatolive.tracking.config.TrackingProperties;
import com.tomatolive.tracking.service.EtaProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Strictly read-only data aggregator for AI support.
 *
 * Reads PostgreSQL first via {@link SupportPostgresReader} (one consistent REPEATABLE_READ
 * transaction, recorded as pgReadAt), then separately reads Redis location metadata
 * (recorded as redisCheckedAt). PostgreSQL and Redis are NOT treated as a single atomic snapshot.
 */
@Service
public class SupportOrderDataService {

    private static final Logger log = LoggerFactory.getLogger(SupportOrderDataService.class);
    private static final double EARTH_RADIUS_KM = 6371.0088;

    private final SupportPostgresReader postgresReader;
    private final RiderGeoStore riderGeoStore;
    private final EtaProvider etaProvider;
    private final SupportProperties supportProperties;
    private final TrackingProperties trackingProperties;

    public SupportOrderDataService(
            SupportPostgresReader postgresReader,
            RiderGeoStore riderGeoStore,
            EtaProvider etaProvider,
            SupportProperties supportProperties,
            TrackingProperties trackingProperties
    ) {
        this.postgresReader = postgresReader;
        this.riderGeoStore = riderGeoStore;
        this.etaProvider = etaProvider;
        this.supportProperties = supportProperties;
        this.trackingProperties = trackingProperties;
    }

    public Optional<SupportOrderSnapshot> loadSnapshot(UUID orderId, Instant now) {
        SupportPostgresReader.PgOrderBundle pg = postgresReader.readBundle(orderId, now);
        if (pg == null) {
            return Optional.empty();
        }

        boolean redisAvailable = true;
        Instant redisCheckedAt = null;
        RiderGeoStore.RedisLocationSnapshot redisLoc = null;
        OrderRepository.OrderTrackingSnapshotRow row = pg.row();

        if (row.getRiderId() != null) {
            redisCheckedAt = Instant.now();
            try {
                redisLoc = riderGeoStore.getLocationMetadata(row.getRiderId()).orElse(null);
            } catch (RuntimeException ex) {
                redisAvailable = false;
                log.warn("Redis unavailable during support location lookup for orderId={}", orderId);
            }
        }

        SupportOrderSnapshot.RiderEvidence riderEvidence = buildRiderEvidence(row, redisLoc, now);

        // Force recompute so support never returns a throttled stale cached ETA entry
        EtaPayload eta = etaProvider.calculateEta(
                row.getOrderId(),
                row.getStatus(),
                row.getRestaurantLat(),
                row.getRestaurantLng(),
                row.getDeliveryLat(),
                row.getDeliveryLng(),
                riderEvidence.latitude(),
                riderEvidence.longitude(),
                true,
                now
        );

        Double baselineSec = computeBaselineRestToDeliverySeconds(
                row.getRestaurantLat(),
                row.getRestaurantLng(),
                row.getDeliveryLat(),
                row.getDeliveryLng()
        );

        return Optional.of(new SupportOrderSnapshot(
                row.getOrderId(),
                row.getCustomerUserId(),
                row.getStatus(),
                row.getPaymentStatus(),
                row.getDispatchStatus(),
                pg.orderCreatedAt(),
                row.getUpdatedAt(),
                row.getRestaurantLat(),
                row.getRestaurantLng(),
                row.getDeliveryLat(),
                row.getDeliveryLng(),
                pg.history(),
                pg.payment(),
                pg.dispatch(),
                pg.offerCounts(),
                riderEvidence,
                eta,
                baselineSec,
                pg.pgReadAt(),
                redisCheckedAt,
                redisAvailable
        ));
    }

    private SupportOrderSnapshot.RiderEvidence buildRiderEvidence(
            OrderRepository.OrderTrackingSnapshotRow row,
            RiderGeoStore.RedisLocationSnapshot redisLoc,
            Instant now
    ) {
        if (row.getRiderId() == null) {
            return SupportOrderSnapshot.RiderEvidence.unassigned();
        }

        BigDecimal lat = null;
        BigDecimal lng = null;
        Instant recordedAt = null;
        String source = "NONE";

        Instant pgAt = row.getRiderLocationAt();
        if (redisLoc != null) {
            Instant redisAt = Instant.ofEpochMilli(redisLoc.timestampMillis());
            if (pgAt == null || !redisAt.isBefore(pgAt)) {
                lat = redisLoc.latitude();
                lng = redisLoc.longitude();
                recordedAt = redisAt;
                source = "REDIS_LIVE";
            }
        }
        if (recordedAt == null && pgAt != null && row.getRiderLat() != null && row.getRiderLng() != null) {
            lat = row.getRiderLat();
            lng = row.getRiderLng();
            recordedAt = pgAt;
            source = "POSTGRES_FALLBACK";
        }

        Long ageSeconds = recordedAt != null ? Math.max(0L, Duration.between(recordedAt, now).toSeconds()) : null;
        boolean fresh = Boolean.TRUE.equals(row.getRiderOnline())
                && ageSeconds != null
                && ageSeconds <= supportProperties.resolvedDelay().resolvedRiderStaleSeconds();

        Double distanceKm = null;
        if (lat != null && lng != null && row.getDeliveryLat() != null && row.getDeliveryLng() != null) {
            distanceKm = haversineKm(
                    lat.doubleValue(),
                    lng.doubleValue(),
                    row.getDeliveryLat().doubleValue(),
                    row.getDeliveryLng().doubleValue()
            );
        }

        return new SupportOrderSnapshot.RiderEvidence(
                row.getRiderId(),
                true,
                row.getRiderOnline(),
                source,
                lat,
                lng,
                recordedAt,
                ageSeconds,
                fresh,
                distanceKm
        );
    }

    private Double computeBaselineRestToDeliverySeconds(
            BigDecimal restLat,
            BigDecimal restLng,
            BigDecimal delLat,
            BigDecimal delLng
    ) {
        if (restLat == null || restLng == null || delLat == null || delLng == null) {
            return null;
        }
        double km = haversineKm(
                restLat.doubleValue(),
                restLng.doubleValue(),
                delLat.doubleValue(),
                delLng.doubleValue()
        );
        double roadKm = km * trackingProperties.resolvedRoadFactor();
        double speedKmPerSec = trackingProperties.resolvedAvgSpeedKmh() / 3600.0;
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
}
