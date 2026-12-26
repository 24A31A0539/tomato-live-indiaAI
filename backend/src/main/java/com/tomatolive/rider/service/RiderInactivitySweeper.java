package com.tomatolive.rider.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderRepository.ActiveRiderOrderRow;
import com.tomatolive.tracking.api.dto.TrackingRiderOfflinePayload;
import com.tomatolive.tracking.service.TrackingEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Marks riders offline after 60 seconds (configurable) without a fresh location update
 * and removes their entries from Redis GEO + metadata hash.
 *
 * Uses a targeted column-only PostgreSQL UPDATE ... RETURNING id so it can NEVER overwrite
 * concurrently updated reserved_capacity, active_capacity, or fresh GPS coordinates.
 */
@Component
@ConditionalOnProperty(name = "app.dispatch.worker-enabled", havingValue = "true", matchIfMissing = true)
public class RiderInactivitySweeper {

    private static final Logger log = LoggerFactory.getLogger(RiderInactivitySweeper.class);

    private static final String MARK_STALE_OFFLINE_SQL = """
            UPDATE rider_profiles
               SET is_online = false,
                   updated_at = ?
             WHERE is_online = true
               AND (last_location_at IS NULL OR last_location_at < ?)
            RETURNING id, last_location_at
            """;

    private final JdbcTemplate jdbcTemplate;
    private final RiderGeoStore riderGeoStore;
    private final DispatchProperties dispatchProperties;
    private final TransactionTemplate transactionTemplate;
    private OrderRepository orderRepository;
    private TrackingEventPublisher trackingEventPublisher;

    public RiderInactivitySweeper(
            JdbcTemplate jdbcTemplate,
            RiderGeoStore riderGeoStore,
            DispatchProperties dispatchProperties,
            TransactionTemplate transactionTemplate
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.riderGeoStore = riderGeoStore;
        this.dispatchProperties = dispatchProperties;
        this.transactionTemplate = transactionTemplate;
    }

    @Autowired(required = false)
    public void configureTracking(
            OrderRepository orderRepository,
            TrackingEventPublisher trackingEventPublisher
    ) {
        this.orderRepository = orderRepository;
        this.trackingEventPublisher = trackingEventPublisher;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.inactivity-sweep-ms:5000}")
    public void sweepInactiveRiders() {
        Instant now = Instant.now();
        Instant cutoff = now.minusMillis(dispatchProperties.resolvedRiderOfflineMillis());

        List<OfflinedRider> offlined = transactionTemplate.execute(status ->
                jdbcTemplate.query(
                        MARK_STALE_OFFLINE_SQL,
                        (rs, rowNum) -> {
                            Timestamp ts = rs.getTimestamp("last_location_at");
                            return new OfflinedRider(
                                    rs.getObject("id", UUID.class),
                                    ts == null ? null : ts.toInstant()
                            );
                        },
                        Timestamp.from(now),
                        Timestamp.from(cutoff)
                ));

        if (offlined == null || offlined.isEmpty()) {
            return;
        }

        int removedFromRedis = 0;
        for (OfflinedRider rider : offlined) {
            try {
                riderGeoStore.removeRider(rider.id());
                removedFromRedis += 1;
            } catch (Exception ex) {
                log.warn("Failed to remove inactive rider {} from Redis GEO: {}", rider.id(), ex.getMessage());
            }
        }
        publishRiderOfflineEvents(offlined, now);
        log.info("Marked {} inactive rider(s) offline (removed {} from Redis GEO)", offlined.size(), removedFromRedis);
    }

    private void publishRiderOfflineEvents(List<OfflinedRider> offlined, Instant now) {
        if (orderRepository == null || trackingEventPublisher == null) {
            return;
        }
        try {
            java.util.Map<UUID, Instant> lastLocByRider = new java.util.HashMap<>();
            for (OfflinedRider r : offlined) {
                lastLocByRider.put(r.id(), r.lastLocationAt());
            }
            List<ActiveRiderOrderRow> activeOrders = orderRepository.findActiveOrdersByRiderIds(lastLocByRider.keySet());
            for (ActiveRiderOrderRow order : activeOrders) {
                trackingEventPublisher.publishRiderOffline(new TrackingRiderOfflinePayload(
                        order.getOrderId(),
                        order.getRiderId(),
                        false,
                        true,
                        lastLocByRider.get(order.getRiderId()),
                        now
                ));
            }
        } catch (Exception ex) {
            log.warn("Failed to publish rider_offline tracking events: {}", ex.getMessage());
        }
    }

    private record OfflinedRider(UUID id, Instant lastLocationAt) {
    }
}
