package com.tomatolive.tracking.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderRepository.OrderOwnerProjection;
import com.tomatolive.order.repository.OrderRepository.OrderTrackingSnapshotRow;
import com.tomatolive.tracking.api.dto.EtaPayload;
import com.tomatolive.tracking.api.dto.LocationPayload;
import com.tomatolive.tracking.api.dto.RiderTrackingPayload;
import com.tomatolive.tracking.api.dto.TrackingEvent;
import com.tomatolive.tracking.api.dto.TrackingSnapshotPayload;
import com.tomatolive.tracking.service.OrderTrackingRegistry.RegistrationResult;
import com.tomatolive.tracking.service.OrderTrackingRegistry.TrackedConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Coordinates race-free SSE tracking streams using the exact happens-before protocol:
 *   1. Authenticate & authorize CUSTOMER ownership (401/403/404 before any SSE/Redis side effect).
 *   2. Register connection in buffering=true mode & await Redis subscribe ack.
 *   3. Read preWatermarkId & oldestRetainedId from `tracking:milestones:<orderId>` FIRST.
 *   4. Open a fresh REQUIRES_NEW + READ_COMMITTED transaction and run ONE joined SELECT snapshot.
 *   5. Replay contiguous milestones in (Last-Event-ID, preWatermarkId] BEFORE snapshot (statusRank <= pgSnapshot).
 *   6. Emit authoritative pgSnapshot with id=preWatermarkId (or omit id when empty/degraded).
 *   7. Drain live buffer (dropping <= preWatermarkId & stale domain updates) and go live.
 *
 * NOTE: This class intentionally has NO @Transactional annotation on openStream().
 */
@Service
public class OrderTrackingService {

    private static final Logger log = LoggerFactory.getLogger(OrderTrackingService.class);

    private final OrderRepository orderRepository;
    private final OrderTrackingRegistry registry;
    private final EtaProvider etaProvider;
    private final StringRedisTemplate redisTemplate;
    private final DispatchProperties dispatchProperties;
    private final TrackingHealthMonitor healthMonitor;
    private final TransactionTemplate freshReadTx;

    public OrderTrackingService(
            OrderRepository orderRepository,
            OrderTrackingRegistry registry,
            EtaProvider etaProvider,
            StringRedisTemplate redisTemplate,
            DispatchProperties dispatchProperties,
            TrackingHealthMonitor healthMonitor,
            PlatformTransactionManager transactionManager
    ) {
        this.orderRepository = orderRepository;
        this.registry = registry;
        this.etaProvider = etaProvider;
        this.redisTemplate = redisTemplate;
        this.dispatchProperties = dispatchProperties;
        this.healthMonitor = healthMonitor;

        this.freshReadTx = new TransactionTemplate(transactionManager);
        this.freshReadTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.freshReadTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.freshReadTx.setReadOnly(true);

        this.registry.onRedisRecoveryResync(this::resyncAllAfterRedisRecovery);
    }

    public SseEmitter openStream(AuthenticatedUser caller, UUID orderId, String lastEventIdHeader) {
        // 1. Strict CUSTOMER-only ownership check before creating emitter or touching Redis
        if (!caller.hasRole(RoleName.CUSTOMER)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Only customers can track orders.");
        }

        OrderOwnerProjection owner = freshReadTx.execute(status ->
                orderRepository.findOrderOwnerById(orderId).orElse(null));
        if (owner == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found.");
        }
        if (!owner.getCustomerUserId().equals(caller.userId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to track this order.");
        }

        // 2. Register in buffering=true mode & confirm Redis Pub/Sub subscribe ack
        RegistrationResult reg = registry.register(orderId);
        TrackedConnection conn = reg.connection();
        boolean redisReady = reg.subscribed() && healthMonitor.isRedisAvailable();

        try {
            // 3. Read Redis milestone stream bounds strictly BEFORE reading PostgreSQL snapshot
            StreamBounds bounds = redisReady ? readMilestoneBounds(orderId) : StreamBounds.markUnavailable();
            boolean degraded = !redisReady || bounds.unavailable();

            // 4. Read authoritative PostgreSQL snapshot in a fresh REQUIRES_NEW READ_COMMITTED txn
            OrderTrackingSnapshotRow row = freshReadTx.execute(status ->
                    orderRepository.findTrackingSnapshotById(orderId).orElse(null));
            if (row == null) {
                registry.unregister(conn);
                throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found.");
            }

            // 5. Determine whether Last-Event-ID is contiguous with retained milestone history
            ReplayPlan replayPlan = degraded
                    ? new ReplayPlan(List.of(), lastEventIdHeader != null && !lastEventIdHeader.isBlank())
                    : buildReplayPlan(orderId, lastEventIdHeader, bounds, row.getStatus());

            // 6. Build authoritative snapshot payload
            Instant now = Instant.now();
            TrackingSnapshotPayload snapshot = buildSnapshotPayload(row, replayPlan.replayGap(), degraded, now);

            // 7. Replay milestones (if contiguous) -> emit snapshot -> drain live buffer -> go live
            registry.finishSnapshotAndDrainBuffer(
                    conn,
                    degraded ? null : bounds.watermarkId(),
                    snapshot,
                    replayPlan.events(),
                    row.getStatus().isTerminal()
            );
            return conn.emitter();
        } catch (ApiException ex) {
            registry.unregister(conn);
            throw ex;
        } catch (Exception ex) {
            registry.unregister(conn);
            log.error("Failed to initialize SSE tracking stream for order {}", orderId, ex);
            throw ex;
        }
    }

    /**
     * Periodic PostgreSQL resynchronization while Redis Pub/Sub is unavailable.
     * Queries ONLY orders that currently have open SSE connections on this instance.
     */
    @Scheduled(fixedDelayString = "${app.tracking.degraded-resync-ms:15000}", initialDelay = 15000)
    public void degradedResyncTick() {
        if (healthMonitor.isRedisAvailable()) {
            return;
        }
        Set<UUID> orderIds = registry.activeOrderIds();
        if (orderIds.isEmpty()) {
            return;
        }

        List<OrderTrackingSnapshotRow> rows = freshReadTx.execute(status ->
                orderRepository.findTrackingSnapshotsByIds(orderIds));
        if (rows == null || rows.isEmpty()) {
            return;
        }

        Instant now = Instant.now();
        for (OrderTrackingSnapshotRow row : rows) {
            TrackingSnapshotPayload snapshot = buildSnapshotPayload(row, false, true, now);
            registry.pushDegradedSnapshot(row.getOrderId(), snapshot);
        }
    }

    /**
     * Runs once after Redis recovers and all active ref-counted topics confirm re-subscription.
     * Uses the exact same preWatermarkId -> REQUIRES_NEW READ_COMMITTED snapshot -> drain protocol.
     */
    void resyncAllAfterRedisRecovery() {
        Set<UUID> orderIds = registry.activeOrderIds();
        if (orderIds.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (UUID orderId : orderIds) {
            try {
                StreamBounds bounds = readMilestoneBounds(orderId);
                if (bounds.unavailable()) {
                    healthMonitor.markUnavailable("Unable to read milestone watermark during recovery for " + orderId);
                    return;
                }
                OrderTrackingSnapshotRow row = freshReadTx.execute(status ->
                        orderRepository.findTrackingSnapshotById(orderId).orElse(null));
                if (row == null) {
                    continue;
                }
                TrackingSnapshotPayload snapshot = buildSnapshotPayload(row, false, false, now);
                for (TrackedConnection conn : registry.connectionsForOrder(orderId)) {
                    registry.finishSnapshotAndDrainBuffer(
                            conn,
                            bounds.watermarkId(),
                            snapshot,
                            List.of(),
                            row.getStatus().isTerminal()
                    );
                }
            } catch (Exception ex) {
                healthMonitor.markUnavailable("Recovery snapshot failed for " + orderId + ": " + ex.getMessage());
                log.warn("Error resyncing order {} after Redis recovery: {}", orderId, ex.getMessage());
            }
        }
    }

    StreamBounds readMilestoneBounds(UUID orderId) {
        String key = TrackingEventPublisher.milestonesKey(orderId);
        try {
            List<MapRecord<String, Object, Object>> oldest = redisTemplate.opsForStream()
                    .range(key, Range.unbounded(), Limit.limit().count(1));
            List<MapRecord<String, Object, Object>> latest = redisTemplate.opsForStream()
                    .reverseRange(key, Range.unbounded(), Limit.limit().count(1));

            String oldestId = (oldest != null && !oldest.isEmpty()) ? oldest.get(0).getId().getValue() : null;
            String watermarkId = (latest != null && !latest.isEmpty()) ? latest.get(0).getId().getValue() : null;
            return new StreamBounds(oldestId, watermarkId, false);
        } catch (Exception ex) {
            healthMonitor.markUnavailable("Failed to read milestone bounds for " + orderId + ": " + ex.getMessage());
            return StreamBounds.markUnavailable();
        }
    }

    ReplayPlan buildReplayPlan(
            UUID orderId,
            String lastEventIdHeader,
            StreamBounds bounds,
            OrderStatus pgStatus
    ) {
        if (lastEventIdHeader == null || lastEventIdHeader.isBlank()) {
            return new ReplayPlan(List.of(), false);
        }

        String lastId = lastEventIdHeader.trim();
        if (TrackingEvent.parseStreamId(lastId) == null) {
            return new ReplayPlan(List.of(), true);
        }

        if (bounds.oldestRetainedId() == null || bounds.watermarkId() == null) {
            // Stream expired/empty/flushed — skip partial replay, emit authoritative snapshot
            return new ReplayPlan(List.of(), true);
        }

        if (TrackingEvent.compareStreamIds(lastId, bounds.oldestRetainedId()) < 0) {
            // Older than retained history (evicted) — never send incomplete tail
            return new ReplayPlan(List.of(), true);
        }

        if (TrackingEvent.compareStreamIds(lastId, bounds.watermarkId()) > 0) {
            // Client cursor ahead of Redis (e.g. post-flush reset) — reset via authoritative snapshot
            return new ReplayPlan(List.of(), true);
        }

        if (TrackingEvent.compareStreamIds(lastId, bounds.watermarkId()) == 0) {
            return new ReplayPlan(List.of(), false);
        }

        String key = TrackingEventPublisher.milestonesKey(orderId);
        List<MapRecord<String, Object, Object>> records;
        try {
            // Inclusive range then filter > lastId so watermarkId is always included
            records = redisTemplate.opsForStream().range(
                    key,
                    Range.closed(lastId, bounds.watermarkId())
            );
        } catch (Exception ex) {
            healthMonitor.markUnavailable("Failed to read replay stream for " + orderId + ": " + ex.getMessage());
            return new ReplayPlan(List.of(), true);
        }

        if (records == null || records.isEmpty()) {
            return new ReplayPlan(List.of(), false);
        }

        int maxAllowedRank = TrackingEvent.statusRank(pgStatus);
        List<TrackingEvent> replay = new ArrayList<>();
        for (MapRecord<String, Object, Object> rec : records) {
            String recId = rec.getId().getValue();
            if (TrackingEvent.compareStreamIds(recId, lastId) <= 0) {
                continue;
            }
            Map<Object, Object> body = rec.getValue();
            Object typeRaw = body.get("type");
            Object payloadRaw = body.get("payload");
            if (typeRaw == null || payloadRaw == null) {
                continue;
            }
            TrackingEvent ev = registry.buildTrackingEvent(recId, typeRaw.toString(), payloadRaw.toString());
            if (ev == null || "location".equals(ev.eventName())) {
                continue;
            }
            if ("status".equals(ev.eventName()) && ev.status() != null
                    && TrackingEvent.statusRank(ev.status()) > maxAllowedRank) {
                continue;
            }
            replay.add(ev);
        }
        return new ReplayPlan(replay, false);
    }

    TrackingSnapshotPayload buildSnapshotPayload(
            OrderTrackingSnapshotRow row,
            boolean replayGap,
            boolean degraded,
            Instant now
    ) {
        TrackingSnapshotPayload.RestaurantCoords restCoords =
                new TrackingSnapshotPayload.RestaurantCoords(row.getRestaurantId(), row.getRestaurantLat(), row.getRestaurantLng());
        TrackingSnapshotPayload.DeliveryCoords deliveryCoords =
                (row.getDeliveryLat() != null && row.getDeliveryLng() != null)
                        ? new TrackingSnapshotPayload.DeliveryCoords(row.getDeliveryLat(), row.getDeliveryLng())
                        : null;

        RiderTrackingPayload rider = null;
        if (row.getRiderId() != null) {
            boolean online = Boolean.TRUE.equals(row.getRiderOnline());
            boolean stale = !online
                    || row.getRiderLocationAt() == null
                    || row.getRiderLocationAt().isBefore(now.minusMillis(dispatchProperties.resolvedRiderOfflineMillis()));
            LocationPayload loc = (row.getRiderLat() != null && row.getRiderLng() != null)
                    ? new LocationPayload(row.getRiderLat(), row.getRiderLng(), row.getRiderLocationAt(), stale)
                    : null;
            rider = new RiderTrackingPayload(row.getRiderId(), online, loc);
        }

        EtaPayload eta = etaProvider.calculateEta(
                row.getOrderId(),
                row.getStatus(),
                row.getRestaurantLat(),
                row.getRestaurantLng(),
                row.getDeliveryLat(),
                row.getDeliveryLng(),
                row.getRiderLat(),
                row.getRiderLng(),
                true,
                now
        );

        return new TrackingSnapshotPayload(
                row.getOrderId(),
                row.getStatus(),
                row.getPaymentStatus(),
                row.getDispatchStatus(),
                row.getUpdatedAt(),
                restCoords,
                deliveryCoords,
                rider,
                eta,
                replayGap,
                degraded
        );
    }

    record StreamBounds(String oldestRetainedId, String watermarkId, boolean unavailable) {
        static StreamBounds markUnavailable() {
            return new StreamBounds(null, null, true);
        }
    }

    record ReplayPlan(List<TrackingEvent> events, boolean replayGap) {
    }
}
