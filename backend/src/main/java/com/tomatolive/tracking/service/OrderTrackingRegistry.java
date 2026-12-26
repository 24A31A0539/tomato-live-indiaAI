package com.tomatolive.tracking.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.tracking.api.dto.TrackingEvent;
import com.tomatolive.tracking.api.dto.TrackingSnapshotPayload;
import com.tomatolive.tracking.config.TrackingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manages per-instance SSE connections, ref-counted Redis Pub/Sub subscriptions with
 * server-confirmed subscription readiness (PUBSUB NUMSUB), buffer-then-drain ordering,
 * monotonic guards, bounded per-connection mailboxes, and an isolated writer pool protecting
 * shared threads from slow/blocked Tomcat socket writes.
 */
@Component
public class OrderTrackingRegistry implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(OrderTrackingRegistry.class);
    private static final int MAX_BUFFER_EVENTS = 64;
    private static final long NUMSUB_POLL_MS = 25L;

    /**
     * Queries Redis PUBSUB NUMSUB via Lua so it returns a scalar Long cleanly across Redis drivers.
     */
    private static final DefaultRedisScript<Long> PUBSUB_NUMSUB_SCRIPT = new DefaultRedisScript<>("""
            local res = redis.call('PUBSUB', 'NUMSUB', ARGV[1])
            return tonumber(res[2]) or 0
            """, Long.class);

    private final RedisMessageListenerContainer listenerContainer;
    private final StringRedisTemplate redisTemplate;
    private final ExecutorService sseWriterExecutor;
    private final ObjectMapper objectMapper;
    private final TrackingProperties properties;
    private final TrackingHealthMonitor healthMonitor;

    private final ConcurrentHashMap<UUID, Set<TrackedConnection>> connectionsByOrder = new ConcurrentHashMap<>();
    private final AtomicInteger totalConnections = new AtomicInteger(0);
    private final AtomicInteger stuckWriterCount = new AtomicInteger(0);
    private final List<Runnable> recoveryResyncCallbacks = new CopyOnWriteArrayList<>();

    public OrderTrackingRegistry(
            RedisMessageListenerContainer listenerContainer,
            StringRedisTemplate redisTemplate,
            @Qualifier("sseWriterExecutor") ExecutorService sseWriterExecutor,
            ObjectMapper objectMapper,
            TrackingProperties properties,
            TrackingHealthMonitor healthMonitor
    ) {
        this.listenerContainer = listenerContainer;
        this.redisTemplate = redisTemplate;
        this.sseWriterExecutor = sseWriterExecutor;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.healthMonitor = healthMonitor;
        this.healthMonitor.onRecovery(this::handleRedisRecovery);
    }

    public void onRedisRecoveryResync(Runnable callback) {
        this.recoveryResyncCallbacks.add(callback);
    }

    public Set<UUID> activeOrderIds() {
        return Set.copyOf(connectionsByOrder.keySet());
    }

    public int totalOpenConnections() {
        return totalConnections.get();
    }

    public int openConnectionsForOrder(UUID orderId) {
        Set<TrackedConnection> set = connectionsByOrder.get(orderId);
        return set == null ? 0 : set.size();
    }

    /**
     * Registers a new connection in buffering=true mode and subscribes to Redis Pub/Sub
     * (awaiting Redis subscribe ack when this is the first local subscriber for the order).
     * Enforces per-instance connection caps and writer-pool saturation protection.
     */
    public RegistrationResult register(UUID orderId) {
        if (stuckWriterCount.get() >= Math.max(1, properties.resolvedWriterMaxThreads() - 1)) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SSE_WRITERS_BUSY",
                    "Live tracking writer pool is temporarily saturated. Please retry shortly.");
        }

        int newTotal = totalConnections.incrementAndGet();
        if (newTotal > properties.resolvedMaxTotalEmitters()) {
            totalConnections.decrementAndGet();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TOO_MANY_CONNECTIONS",
                    "Maximum concurrent tracking connections reached on this instance.");
        }

        SseEmitter emitter = new SseEmitter(properties.resolvedEmitterTimeoutMs());
        TrackedConnection conn = new TrackedConnection(orderId, emitter, properties.resolvedMailboxCapacity());

        boolean[] isFirstSubscriber = {false};
        Set<TrackedConnection> orderSet;
        try {
            orderSet = connectionsByOrder.compute(orderId, (id, existing) -> {
                Set<TrackedConnection> target = existing != null ? existing : new CopyOnWriteArraySet<>();
                if (target.size() >= properties.resolvedMaxEmittersPerOrder()) {
                    throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TOO_MANY_CONNECTIONS",
                            "Maximum concurrent tracking connections reached for this order.");
                }
                if (target.isEmpty()) {
                    isFirstSubscriber[0] = true;
                }
                target.add(conn);
                return target;
            });
        } catch (ApiException ex) {
            totalConnections.decrementAndGet();
            throw ex;
        }

        emitter.onCompletion(() -> unregister(conn));
        emitter.onTimeout(() -> {
            unregister(conn);
            safeComplete(emitter);
        });
        emitter.onError(ex -> unregister(conn));

        boolean subscribed = ensureSubscribed(orderId, isFirstSubscriber[0]);
        if (!subscribed) {
            conn.setNeedsResync(true);
        }
        return new RegistrationResult(conn, subscribed);
    }

    private boolean ensureSubscribed(UUID orderId, boolean isFirst) {
        if (!healthMonitor.isRedisAvailable()) {
            return false;
        }
        String channel = TrackingEventPublisher.channelKey(orderId);
        if (isFirst) {
            try {
                listenerContainer.addMessageListener(this, new ChannelTopic(channel));
            } catch (Exception ex) {
                healthMonitor.markUnavailable("Failed to subscribe " + channel + ": " + ex.getMessage());
                return false;
            }
        }
        return awaitSubscriptionReady(channel);
    }

    /**
     * Queries Redis directly via PUBSUB NUMSUB until Redis confirms >= 1 active subscriber
     * for this channel (handles asynchronous registration inside RedisMessageListenerContainer).
     */
    boolean awaitSubscriptionReady(String channel) {
        long deadlineMs = System.currentTimeMillis() + properties.resolvedSubscribeAckTimeoutMs();
        while (System.currentTimeMillis() <= deadlineMs) {
            try {
                Long count = redisTemplate.execute(PUBSUB_NUMSUB_SCRIPT, List.of(), channel);
                if (count != null && count >= 1L) {
                    return true;
                }
            } catch (Exception ex) {
                healthMonitor.markUnavailable("Failed PUBSUB NUMSUB check for " + channel + ": " + ex.getMessage());
                return false;
            }
            try {
                Thread.sleep(NUMSUB_POLL_MS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        healthMonitor.markUnavailable("Timed out confirming Redis subscription for " + channel);
        return false;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        if (!channel.startsWith(TrackingEventPublisher.CHANNEL_PREFIX)) {
            return;
        }
        UUID orderId;
        try {
            orderId = UUID.fromString(channel.substring(TrackingEventPublisher.CHANNEL_PREFIX.length()));
        } catch (IllegalArgumentException ex) {
            return;
        }

        Set<TrackedConnection> subscribers = connectionsByOrder.get(orderId);
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }

        String raw = new String(message.getBody(), StandardCharsets.UTF_8);
        TrackingEvent event = parsePubSubMessage(raw);
        if (event == null) {
            return;
        }

        for (TrackedConnection conn : subscribers) {
            deliverOrBuffer(conn, event);
        }
    }

    /**
     * Completes the buffer-then-drain phase for a connection after sending its authoritative snapshot
     * (and any contiguous replayed milestones).
     */
    public void finishSnapshotAndDrainBuffer(
            TrackedConnection conn,
            String preWatermarkId,
            TrackingSnapshotPayload snapshot,
            List<TrackingEvent> replayedMilestones,
            boolean completeAfterSnapshot
    ) {
        synchronized (conn) {
            if (conn.isClosed()) {
                return;
            }

            // 1. Replay contiguous milestones strictly before authoritative snapshot
            if (replayedMilestones != null) {
                for (TrackingEvent milestone : replayedMilestones) {
                    if (shouldEmitMilestoneOnConnection(conn, milestone, null, null)) {
                        recordAcceptedState(conn, milestone);
                        enqueueFrame(conn, milestone);
                    }
                }
            }

            // 2. Emit authoritative snapshot (updates status rank & location watermark)
            String snapshotJson;
            try {
                snapshotJson = objectMapper.writeValueAsString(snapshot);
            } catch (Exception ex) {
                log.error("Failed to serialize snapshot for order {}", conn.orderId(), ex);
                closeWithError(conn, ex);
                return;
            }

            TrackingEvent snapshotEvent = new TrackingEvent(
                    (snapshot.degraded() || preWatermarkId == null) ? null : preWatermarkId,
                    "snapshot",
                    snapshotJson,
                    snapshot.status(),
                    snapshot.updatedAt(),
                    snapshot.rider() != null ? snapshot.rider().id() : null,
                    snapshot.rider() != null && snapshot.rider().location() != null
                            ? snapshot.rider().location().timestamp()
                            : null,
                    true
            );
            conn.applyAuthoritativeSnapshot(snapshot, preWatermarkId);
            enqueueFrame(conn, snapshotEvent);

            if (completeAfterSnapshot || snapshot.status().isTerminal()) {
                conn.setBuffering(false);
                conn.drainBufferClear();
                conn.markCompleteAfterFlush();
                scheduleFlush(conn);
                return;
            }

            // 3. Drain live events buffered during snapshot read, dropping duplicates & stale items
            List<TrackingEvent> buffered = conn.drainBuffer();
            buffered.sort((a, b) -> {
                if (a.id() != null && b.id() != null) {
                    return TrackingEvent.compareStreamIds(a.id(), b.id());
                }
                return 0;
            });

            for (TrackingEvent ev : buffered) {
                if (shouldEmitLiveEvent(conn, ev, preWatermarkId)) {
                    recordAcceptedState(conn, ev);
                    enqueueFrame(conn, ev);
                    if ("status".equals(ev.eventName()) && ev.status() != null && ev.status().isTerminal()) {
                        conn.markCompleteAfterFlush();
                        break;
                    }
                }
            }

            conn.setBuffering(false);
        }
        scheduleFlush(conn);
    }

    /**
     * Pushes a degraded PostgreSQL resync snapshot (with NO stream `id:` so Last-Event-ID is preserved).
     */
    public void pushDegradedSnapshot(UUID orderId, TrackingSnapshotPayload snapshot) {
        Set<TrackedConnection> subscribers = connectionsByOrder.get(orderId);
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(snapshot);
        } catch (Exception ex) {
            return;
        }
        for (TrackedConnection conn : subscribers) {
            synchronized (conn) {
                if (conn.isClosed() || !conn.hasStateChangedForDegradedResync(snapshot)) {
                    continue;
                }
                TrackingEvent event = new TrackingEvent(
                        null, // never emit synthetic ID during Redis outage
                        "snapshot",
                        json,
                        snapshot.status(),
                        snapshot.updatedAt(),
                        snapshot.rider() != null ? snapshot.rider().id() : null,
                        snapshot.rider() != null && snapshot.rider().location() != null
                                ? snapshot.rider().location().timestamp()
                                : null,
                        true
                );
                conn.applyAuthoritativeSnapshot(snapshot, null);
                enqueueFrame(conn, event);
                if (snapshot.status().isTerminal()) {
                    conn.markCompleteAfterFlush();
                }
            }
            scheduleFlush(conn);
        }
    }

    void deliverOrBuffer(TrackedConnection conn, TrackingEvent event) {
        synchronized (conn) {
            if (conn.isClosed()) {
                return;
            }
            if (conn.isBuffering()) {
                conn.bufferEvent(event);
                return;
            }
            if (!shouldEmitLiveEvent(conn, event, conn.lastMilestoneId())) {
                return;
            }
            recordAcceptedState(conn, event);
            enqueueFrame(conn, event);
            if ("status".equals(event.eventName()) && event.status() != null && event.status().isTerminal()) {
                conn.markCompleteAfterFlush();
            }
        }
        scheduleFlush(conn);
    }

    private boolean shouldEmitLiveEvent(TrackedConnection conn, TrackingEvent ev, String watermarkId) {
        // Dedup strictly by milestone Stream ID when present
        if (ev.id() != null && watermarkId != null && TrackingEvent.compareStreamIds(ev.id(), watermarkId) <= 0) {
            return false;
        }
        if (ev.id() != null && conn.lastMilestoneId() != null
                && TrackingEvent.compareStreamIds(ev.id(), conn.lastMilestoneId()) <= 0) {
            return false;
        }
        return shouldEmitMilestoneOnConnection(conn, ev, watermarkId, null);
    }

    private boolean shouldEmitMilestoneOnConnection(
            TrackedConnection conn,
            TrackingEvent ev,
            String ignoredWatermark,
            OrderStatus maxAllowedStatus
    ) {
        return switch (ev.eventName()) {
            case "status" -> {
                if (ev.status() == null) {
                    yield false;
                }
                int rank = TrackingEvent.statusRank(ev.status());
                if (maxAllowedStatus != null && rank > TrackingEvent.statusRank(maxAllowedStatus)) {
                    yield false;
                }
                if (rank < conn.lastStatusRank()) {
                    yield false;
                }
                if (rank == conn.lastStatusRank()
                        && (conn.lastStatusAt() == null || ev.eventTimestamp() == null
                        || !ev.eventTimestamp().isAfter(conn.lastStatusAt()))) {
                    yield false;
                }
                yield true;
            }
            case "rider_assigned" -> {
                // Decoupled from status! Never checks or mutates lastStatusRank for status ordering.
                if (conn.lastStatusRank() >= TrackingEvent.statusRank(OrderStatus.DELIVERED)) {
                    yield false;
                }
                if (ev.riderId() != null && ev.riderId().equals(conn.lastAssignedRiderId())
                        && conn.lastAssignedAt() != null && ev.eventTimestamp() != null
                        && !ev.eventTimestamp().isAfter(conn.lastAssignedAt())) {
                    yield false;
                }
                if (conn.lastAssignedAt() != null && ev.eventTimestamp() != null
                        && ev.eventTimestamp().isBefore(conn.lastAssignedAt())) {
                    yield false;
                }
                yield true;
            }
            case "location" -> {
                if (conn.lastStatusRank() >= TrackingEvent.statusRank(OrderStatus.DELIVERED)) {
                    yield false;
                }
                if (ev.locationTimestamp() == null) {
                    yield false;
                }
                yield conn.lastLocationTs() == null || ev.locationTimestamp().isAfter(conn.lastLocationTs());
            }
            case "rider_offline" -> {
                if (conn.lastStatusRank() >= TrackingEvent.statusRank(OrderStatus.DELIVERED)) {
                    yield false;
                }
                if (conn.lastLocationTs() != null && ev.locationTimestamp() != null
                        && ev.locationTimestamp().isBefore(conn.lastLocationTs())) {
                    yield false;
                }
                yield true;
            }
            default -> true;
        };
    }

    private void recordAcceptedState(TrackedConnection conn, TrackingEvent ev) {
        if (ev.id() != null) {
            if (conn.lastMilestoneId() == null || TrackingEvent.compareStreamIds(ev.id(), conn.lastMilestoneId()) > 0) {
                conn.setLastMilestoneId(ev.id());
            }
        }
        switch (ev.eventName()) {
            case "status" -> {
                if (ev.status() != null) {
                    int rank = TrackingEvent.statusRank(ev.status());
                    if (rank > conn.lastStatusRank()) {
                        conn.setLastStatusRank(rank);
                        conn.setLastStatusAt(ev.eventTimestamp());
                    } else if (rank == conn.lastStatusRank() && ev.eventTimestamp() != null) {
                        conn.setLastStatusAt(ev.eventTimestamp());
                    }
                }
            }
            case "rider_assigned" -> {
                conn.setLastAssignedRiderId(ev.riderId());
                conn.setLastAssignedAt(ev.eventTimestamp());
            }
            case "location" -> conn.setLastLocationTs(ev.locationTimestamp());
            case "rider_offline" -> conn.setLastRiderOnline(false);
            default -> {
            }
        }
    }

    private void enqueueFrame(TrackedConnection conn, TrackingEvent event) {
        if ("location".equals(event.eventName())) {
            // Coalesce high-frequency GPS frames into a single latest slot
            conn.setPendingLocation(event);
            return;
        }
        if (!conn.offerCritical(event)) {
            // Drop any pending location to make room; if still full, client is stalled
            conn.clearPendingLocation();
            closeWithError(conn, new IllegalStateException("SSE client mailbox overflow"));
        }
    }

    private void scheduleFlush(TrackedConnection conn) {
        if (conn.isClosed() || !conn.tryStartFlushing()) {
            return;
        }
        try {
            sseWriterExecutor.execute(() -> flushLoop(conn));
        } catch (RejectedExecutionException ex) {
            conn.finishFlushing();
            closeWithError(conn, ex);
        }
    }

    private void flushLoop(TrackedConnection conn) {
        boolean stuckAccounted = false;
        try {
            while (!conn.isClosed()) {
                TrackingEvent next = conn.pollNextToWrite();
                boolean sendHeartbeat = false;
                if (next == null) {
                    sendHeartbeat = conn.consumePendingHeartbeat();
                }
                if (next == null && !sendHeartbeat) {
                    if (conn.shouldCompleteAfterFlush()) {
                        unregister(conn);
                        safeComplete(conn.emitter());
                    }
                    break;
                }

                conn.markWriteStart(System.currentTimeMillis());
                try {
                    if (next != null) {
                        SseEmitter.SseEventBuilder builder = SseEmitter.event()
                                .name(next.eventName())
                                .data(next.jsonData());
                        if (next.id() != null) {
                            builder.id(next.id());
                        }
                        conn.emitter().send(builder);
                    } else {
                        conn.emitter().send(SseEmitter.event().comment("heartbeat"));
                    }
                } finally {
                    stuckAccounted = conn.clearWriteStartAndWasCounted();
                    if (stuckAccounted) {
                        stuckWriterCount.decrementAndGet();
                        stuckAccounted = false;
                    }
                }
            }
        } catch (Exception ex) {
            closeWithError(conn, ex);
        } finally {
            if (stuckAccounted) {
                stuckWriterCount.decrementAndGet();
            }
            conn.finishFlushing();
            // Re-check in case a producer enqueued right before finishFlushing()
            if (!conn.isClosed() && conn.hasPendingWork()) {
                scheduleFlush(conn);
            }
        }
    }

    /**
     * Centralized heartbeat + blocked-write watchdog.
     * NEVER calls SseEmitter.send() on the scheduler thread!
     */
    @Scheduled(fixedDelayString = "${app.tracking.heartbeat-ms:15000}", initialDelay = 15000)
    public void sendHeartbeatsAndCheckWatchdog() {
        long now = System.currentTimeMillis();
        long writeTimeoutMs = properties.resolvedWriteTimeoutMs();

        for (Set<TrackedConnection> set : connectionsByOrder.values()) {
            for (TrackedConnection conn : set) {
                if (conn.isClosed()) {
                    unregister(conn);
                    continue;
                }
                long writeStarted = conn.writeStartedAt();
                if (writeStarted > 0 && (now - writeStarted) > writeTimeoutMs) {
                    if (conn.markStuckCounted()) {
                        stuckWriterCount.incrementAndGet();
                    }
                    log.warn("Closing stalled SSE connection for order {} (blocked write > {}ms)",
                            conn.orderId(), writeTimeoutMs);
                    closeWithError(conn, new IllegalStateException("SSE write timeout"));
                    continue;
                }
                conn.requestHeartbeat();
                scheduleFlush(conn);
            }
        }
    }

    private void handleRedisRecovery() {
        for (UUID orderId : activeOrderIds()) {
            String channel = TrackingEventPublisher.channelKey(orderId);
            try {
                listenerContainer.addMessageListener(this, new ChannelTopic(channel));
                if (!awaitSubscriptionReady(channel)) {
                    return;
                }
            } catch (Exception ex) {
                healthMonitor.markUnavailable("Recovery re-subscribe failed for " + channel + ": " + ex.getMessage());
                return;
            }
        }
        // Flip active connections back to buffering=true so recovery resync uses buffer-then-drain
        for (Set<TrackedConnection> set : connectionsByOrder.values()) {
            for (TrackedConnection conn : set) {
                if (!conn.isClosed()) {
                    synchronized (conn) {
                        conn.setBuffering(true);
                        conn.setNeedsResync(false);
                    }
                }
            }
        }
        for (Runnable cb : recoveryResyncCallbacks) {
            cb.run();
        }
    }

    public void unregister(TrackedConnection conn) {
        if (!conn.markClosed()) {
            return;
        }
        totalConnections.decrementAndGet();
        UUID orderId = conn.orderId();
        boolean[] becameEmpty = {false};
        connectionsByOrder.computeIfPresent(orderId, (id, set) -> {
            set.remove(conn);
            if (set.isEmpty()) {
                becameEmpty[0] = true;
                return null;
            }
            return set;
        });
        if (becameEmpty[0]) {
            String channel = TrackingEventPublisher.channelKey(orderId);
            try {
                listenerContainer.removeMessageListener(this, new ChannelTopic(channel));
            } catch (Exception ex) {
                log.debug("Ignoring error removing Redis topic {}: {}", channel, ex.getMessage());
            }
        }
    }

    private void closeWithError(TrackedConnection conn, Throwable ex) {
        unregister(conn);
        try {
            conn.emitter().completeWithError(ex);
        } catch (Exception ignored) {
        }
    }

    private void safeComplete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Exception ignored) {
        }
    }

    TrackingEvent parsePubSubMessage(String raw) {
        int first = raw.indexOf('|');
        if (first < 0) {
            return null;
        }
        int second = raw.indexOf('|', first + 1);
        if (second < 0) {
            return null;
        }
        String id = raw.substring(0, first).trim();
        String eventName = raw.substring(first + 1, second).trim();
        String json = raw.substring(second + 1);
        return buildTrackingEvent(id.isEmpty() ? null : id, eventName, json);
    }

    public TrackingEvent buildTrackingEvent(String id, String eventName, String json) {
        try {
            JsonNode node = objectMapper.readTree(json);
            return switch (eventName) {
                case "status" -> new TrackingEvent(
                        id,
                        "status",
                        json,
                        node.hasNonNull("status") ? OrderStatus.valueOf(node.get("status").asText()) : null,
                        parseInstant(node, "timestamp"),
                        null,
                        null,
                        true
                );
                case "rider_assigned" -> new TrackingEvent(
                        id,
                        "rider_assigned",
                        json,
                        null, // rider_assigned NEVER carries order status
                        parseInstant(node, "assigned_at"),
                        parseUuid(node.path("rider"), "id"),
                        parseInstant(node.path("rider").path("location"), "timestamp"),
                        true
                );
                case "location" -> new TrackingEvent(
                        null, // location never updates client Last-Event-ID
                        "location",
                        json,
                        null,
                        null,
                        parseUuid(node, "rider_id"),
                        parseInstant(node, "location_timestamp"),
                        false
                );
                case "rider_offline" -> new TrackingEvent(
                        id,
                        "rider_offline",
                        json,
                        null,
                        parseInstant(node, "timestamp"),
                        parseUuid(node, "rider_id"),
                        parseInstant(node, "last_location_at"),
                        true
                );
                default -> null;
            };
        } catch (Exception ex) {
            log.warn("Failed to parse tracking event '{}' (id={}): {}", eventName, id, ex.getMessage());
            return null;
        }
    }

    private Instant parseInstant(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        try {
            return Instant.parse(node.get(field).asText());
        } catch (Exception ex) {
            return null;
        }
    }

    private UUID parseUuid(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        try {
            return UUID.fromString(node.get(field).asText());
        } catch (Exception ex) {
            return null;
        }
    }

    public Set<TrackedConnection> connectionsForOrder(UUID orderId) {
        Set<TrackedConnection> set = connectionsByOrder.get(orderId);
        return set == null ? Set.of() : Set.copyOf(set);
    }

    public record RegistrationResult(TrackedConnection connection, boolean subscribed) {
    }

    public static final class TrackedConnection {
        private final UUID orderId;
        private final SseEmitter emitter;
        private final int maxMailbox;
        private final Deque<TrackingEvent> criticalQueue = new ArrayDeque<>();
        private final List<TrackingEvent> buffer = new ArrayList<>();
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean flushing = new AtomicBoolean(false);
        private final AtomicBoolean pendingHeartbeat = new AtomicBoolean(false);
        private final AtomicBoolean stuckCounted = new AtomicBoolean(false);

        private volatile boolean buffering = true;
        private volatile boolean needsResync = false;
        private volatile boolean completeAfterFlush = false;
        private volatile long writeStartedAt = 0L;
        private volatile TrackingEvent pendingLocation = null;

        private String lastMilestoneId = null;
        private int lastStatusRank = 0;
        private Instant lastStatusAt = null;
        private UUID lastAssignedRiderId = null;
        private Instant lastAssignedAt = null;
        private Instant lastLocationTs = null;
        private boolean lastRiderOnline = false;
        private String lastDegradedSignature = null;

        TrackedConnection(UUID orderId, SseEmitter emitter, int maxMailbox) {
            this.orderId = orderId;
            this.emitter = emitter;
            this.maxMailbox = maxMailbox;
        }

        UUID orderId() { return orderId; }
        SseEmitter emitter() { return emitter; }
        boolean isClosed() { return closed.get(); }
        boolean markClosed() { return closed.compareAndSet(false, true); }
        boolean isBuffering() { return buffering; }
        void setBuffering(boolean buffering) { this.buffering = buffering; }
        boolean isNeedsResync() { return needsResync; }
        void setNeedsResync(boolean needsResync) { this.needsResync = needsResync; }
        void markCompleteAfterFlush() { this.completeAfterFlush = true; }
        boolean shouldCompleteAfterFlush() { return completeAfterFlush; }
        boolean tryStartFlushing() { return flushing.compareAndSet(false, true); }
        void finishFlushing() { flushing.set(false); }
        long writeStartedAt() { return writeStartedAt; }
        void markWriteStart(long nowMs) { this.writeStartedAt = nowMs; }
        boolean markStuckCounted() { return stuckCounted.compareAndSet(false, true); }
        boolean clearWriteStartAndWasCounted() {
            this.writeStartedAt = 0L;
            return stuckCounted.compareAndSet(true, false);
        }

        String lastMilestoneId() { return lastMilestoneId; }
        void setLastMilestoneId(String id) { this.lastMilestoneId = id; }
        int lastStatusRank() { return lastStatusRank; }
        void setLastStatusRank(int rank) { this.lastStatusRank = rank; }
        Instant lastStatusAt() { return lastStatusAt; }
        void setLastStatusAt(Instant at) { this.lastStatusAt = at; }
        UUID lastAssignedRiderId() { return lastAssignedRiderId; }
        void setLastAssignedRiderId(UUID id) { this.lastAssignedRiderId = id; }
        Instant lastAssignedAt() { return lastAssignedAt; }
        void setLastAssignedAt(Instant at) { this.lastAssignedAt = at; }
        Instant lastLocationTs() { return lastLocationTs; }
        void setLastLocationTs(Instant ts) { this.lastLocationTs = ts; }
        void setLastRiderOnline(boolean online) { this.lastRiderOnline = online; }

        void bufferEvent(TrackingEvent event) {
            if (buffer.size() < MAX_BUFFER_EVENTS) {
                buffer.add(event);
            }
        }

        List<TrackingEvent> drainBuffer() {
            List<TrackingEvent> copy = new ArrayList<>(buffer);
            buffer.clear();
            return copy;
        }

        void drainBufferClear() {
            buffer.clear();
        }

        synchronized boolean offerCritical(TrackingEvent event) {
            if (criticalQueue.size() >= maxMailbox) {
                return false;
            }
            criticalQueue.addLast(event);
            return true;
        }

        void setPendingLocation(TrackingEvent event) { this.pendingLocation = event; }
        void clearPendingLocation() { this.pendingLocation = null; }
        void requestHeartbeat() { this.pendingHeartbeat.set(true); }
        boolean consumePendingHeartbeat() { return pendingHeartbeat.compareAndSet(true, false); }

        synchronized TrackingEvent pollNextToWrite() {
            TrackingEvent crit = criticalQueue.pollFirst();
            if (crit != null) {
                return crit;
            }
            TrackingEvent loc = pendingLocation;
            pendingLocation = null;
            return loc;
        }

        synchronized boolean hasPendingWork() {
            return !criticalQueue.isEmpty() || pendingLocation != null || pendingHeartbeat.get();
        }

        void applyAuthoritativeSnapshot(TrackingSnapshotPayload snapshot, String watermarkId) {
            if (watermarkId != null) {
                this.lastMilestoneId = watermarkId;
            }
            int rank = TrackingEvent.statusRank(snapshot.status());
            if (rank >= this.lastStatusRank) {
                this.lastStatusRank = rank;
                this.lastStatusAt = snapshot.updatedAt();
            }
            if (snapshot.rider() != null) {
                this.lastAssignedRiderId = snapshot.rider().id();
                this.lastRiderOnline = snapshot.rider().online();
                if (snapshot.rider().location() != null && snapshot.rider().location().timestamp() != null) {
                    if (this.lastLocationTs == null || snapshot.rider().location().timestamp().isAfter(this.lastLocationTs)) {
                        this.lastLocationTs = snapshot.rider().location().timestamp();
                    }
                }
            }
            this.lastDegradedSignature = degradedSignature(snapshot);
        }

        boolean hasStateChangedForDegradedResync(TrackingSnapshotPayload snapshot) {
            String sig = degradedSignature(snapshot);
            return !sig.equals(this.lastDegradedSignature);
        }

        private String degradedSignature(TrackingSnapshotPayload s) {
            UUID rId = s.rider() != null ? s.rider().id() : null;
            boolean online = s.rider() != null && s.rider().online();
            Instant locTs = s.rider() != null && s.rider().location() != null ? s.rider().location().timestamp() : null;
            return s.status() + "|" + s.dispatchStatus() + "|" + rId + "|" + online + "|" + locTs;
        }
    }
}
