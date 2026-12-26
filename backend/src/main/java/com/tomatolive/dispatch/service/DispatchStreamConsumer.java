package com.tomatolive.dispatch.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Parallel competing consumers for Redis Stream `stream:dispatch:orders`.
 *
 * - Runs `consumerConcurrency` (default 4) independent worker threads on a dedicated ExecutorService
 *   (does NOT consume scheduler threads used by sweepers, outbox relay, or reconciler).
 * - Each worker uses a unique consumer name (`worker-<instanceId>-<index>`) within the single
 *   consumer group `dispatch-workers`, so Redis delivers each message to one worker at a time.
 * - Calls XACK strictly after DispatchService commits or returns a safe stale/duplicate SKIP_*.
 * - Pending-message reclamation runs in a SINGLE coordinated @Scheduled task (not per worker).
 */
@Component
@ConditionalOnProperty(name = "app.dispatch.worker-enabled", havingValue = "true", matchIfMissing = true)
public class DispatchStreamConsumer {

    private static final Logger log = LoggerFactory.getLogger(DispatchStreamConsumer.class);
    private static final long READ_BATCH_SIZE = 10L;
    private static final long EMPTY_POLL_BACKOFF_MS = 100L;
    private static final long ERROR_POLL_BACKOFF_MS = 500L;
    private static final Duration CLAIM_IDLE_TIME = Duration.ofSeconds(15);

    private final StringRedisTemplate redisTemplate;
    private final DispatchService dispatchService;
    private final DispatchProperties dispatchProperties;
    private final String instanceId;
    private final String reclaimerName;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean groupInitialized = new AtomicBoolean(false);

    private ExecutorService workerExecutor;

    public DispatchStreamConsumer(
            StringRedisTemplate redisTemplate,
            DispatchService dispatchService,
            DispatchProperties dispatchProperties
    ) {
        this.redisTemplate = redisTemplate;
        this.dispatchService = dispatchService;
        this.dispatchProperties = dispatchProperties;
        this.instanceId = UUID.randomUUID().toString().substring(0, 8);
        this.reclaimerName = "reclaimer-" + this.instanceId;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        ensureConsumerGroup();
        startWorkers();
    }

    synchronized void startWorkers() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        int concurrency = dispatchProperties.resolvedConsumerConcurrency();
        AtomicInteger threadIndex = new AtomicInteger(1);
        this.workerExecutor = Executors.newFixedThreadPool(concurrency, runnable -> {
            Thread thread = new Thread(runnable, "dispatch-worker-" + threadIndex.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });

        for (int i = 1; i <= concurrency; i++) {
            String consumerName = "worker-" + instanceId + "-" + i;
            workerExecutor.submit(() -> runWorkerLoop(consumerName));
        }
        log.info("Started {} parallel dispatch consumer worker(s) on '{}' (group='{}')",
                concurrency, dispatchProperties.resolvedStreamKey(), dispatchProperties.resolvedConsumerGroup());
    }

    @PreDestroy
    public synchronized void shutdown() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (workerExecutor != null) {
            workerExecutor.shutdownNow();
            try {
                workerExecutor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void runWorkerLoop(String consumerName) {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            boolean hadMessages = pollOnceForConsumer(consumerName);
            if (!hadMessages && running.get()) {
                sleepQuietly(EMPTY_POLL_BACKOFF_MS);
            }
        }
    }

    boolean pollOnceForConsumer(String consumerName) {
        ensureConsumerGroup();
        if (!groupInitialized.get()) {
            sleepQuietly(ERROR_POLL_BACKOFF_MS);
            return false;
        }

        String streamKey = dispatchProperties.resolvedStreamKey();
        String group = dispatchProperties.resolvedConsumerGroup();
        try {
            List<MapRecord<String, Object, Object>> messages = readGroupMessages(streamKey, group, consumerName);
            if (messages == null || messages.isEmpty()) {
                return false;
            }
            processMessages(streamKey, group, messages);
            return true;
        } catch (Exception ex) {
            if (isNoGroupError(ex)) {
                groupInitialized.set(false);
            }
            log.warn("Consumer '{}' error reading Redis Stream '{}': {}", consumerName, streamKey, ex.getMessage());
            sleepQuietly(ERROR_POLL_BACKOFF_MS);
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private List<MapRecord<String, Object, Object>> readGroupMessages(
            String streamKey,
            String group,
            String consumerName
    ) {
        return redisTemplate.opsForStream().read(
                Consumer.from(group, consumerName),
                StreamReadOptions.empty().count(READ_BATCH_SIZE),
                StreamOffset.create(streamKey, ReadOffset.lastConsumed())
        );
    }

    private synchronized void ensureConsumerGroup() {
        if (groupInitialized.get()) {
            return;
        }
        String streamKey = dispatchProperties.resolvedStreamKey();
        String group = dispatchProperties.resolvedConsumerGroup();
        try {
            redisTemplate.execute((RedisConnection conn) -> {
                try {
                    conn.streamCommands().xGroupCreate(
                            streamKey.getBytes(StandardCharsets.UTF_8),
                            group,
                            ReadOffset.from("0-0"),
                            true
                    );
                    log.info("Created Redis Stream consumer group '{}' on '{}'", group, streamKey);
                } catch (Exception ex) {
                    if (isBusyGroupError(ex)) {
                        log.debug("Redis Stream consumer group '{}' already exists on '{}'", group, streamKey);
                    } else {
                        throw ex;
                    }
                }
                return null;
            });
            groupInitialized.set(true);
        } catch (Exception ex) {
            log.warn("Unable to ensure Redis Stream consumer group '{}' yet: {}", group, ex.getMessage());
        }
    }

    /**
     * Single coordinated reclamation loop (runs once on the scheduler thread, NOT per worker).
     * Reclaims pending messages idle > 15 seconds from any crashed/stalled worker and replays them safely.
     */
    @Scheduled(fixedDelayString = "${app.dispatch.reclaim-poll-ms:10000}", initialDelay = 10000)
    public void reclaimStalledMessages() {
        ensureConsumerGroup();
        if (!groupInitialized.get()) {
            return;
        }

        String streamKey = dispatchProperties.resolvedStreamKey();
        String group = dispatchProperties.resolvedConsumerGroup();

        try {
            PendingMessages pending = redisTemplate.opsForStream().pending(
                    streamKey,
                    group,
                    Range.unbounded(),
                    READ_BATCH_SIZE * 2
            );
            if (pending == null || pending.isEmpty()) {
                return;
            }

            List<RecordId> stalledIds = pending.stream()
                    .filter(pm -> pm.getElapsedTimeSinceLastDelivery().compareTo(CLAIM_IDLE_TIME) >= 0)
                    .map(PendingMessage::getId)
                    .toList();

            if (stalledIds.isEmpty()) {
                return;
            }

            List<MapRecord<String, Object, Object>> claimed = redisTemplate.opsForStream().claim(
                    streamKey,
                    group,
                    reclaimerName,
                    CLAIM_IDLE_TIME,
                    stalledIds.toArray(new RecordId[0])
            );
            processMessages(streamKey, group, claimed);
        } catch (Exception ex) {
            if (isNoGroupError(ex)) {
                groupInitialized.set(false);
            }
            log.warn("Error reclaiming stalled stream messages on '{}': {}", streamKey, ex.getMessage());
        }
    }

    void processMessages(
            String streamKey,
            String group,
            List<MapRecord<String, Object, Object>> messages
    ) {
        if (messages == null || messages.isEmpty()) {
            return;
        }

        for (MapRecord<String, Object, Object> message : messages) {
            Map<Object, Object> body = message.getValue();
            Object orderIdRaw = body.get("orderId");
            Object generationRaw = body.get("generation");

            if (orderIdRaw == null || generationRaw == null) {
                log.warn("Acknowledging malformed dispatch stream record {}: {}", message.getId(), body);
                ack(streamKey, group, message.getId());
                continue;
            }

            UUID orderId;
            long generation;
            try {
                orderId = UUID.fromString(orderIdRaw.toString());
                generation = Long.parseLong(generationRaw.toString());
            } catch (IllegalArgumentException ex) {
                log.warn("Acknowledging unparseable dispatch stream record {}: {}", message.getId(), body);
                ack(streamKey, group, message.getId());
                continue;
            }

            try {
                // Phase A + Phase B run inside processOrderReady; XACK runs ONLY after commit or safe SKIP_*
                dispatchService.processOrderReady(orderId, generation);
                ack(streamKey, group, message.getId());
            } catch (Exception ex) {
                // Do NOT XACK so reclaimStalledMessages can retry safely
                log.error("Failed to process dispatch record {} (order={}, gen={}); leaving unacked for retry",
                        message.getId(), orderId, generation, ex);
            }
        }
    }

    private void ack(String streamKey, String group, RecordId recordId) {
        redisTemplate.opsForStream().acknowledge(streamKey, group, recordId);
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean isBusyGroupError(Throwable ex) {
        return containsMessage(ex, "BUSYGROUP");
    }

    private boolean isNoGroupError(Throwable ex) {
        return containsMessage(ex, "NOGROUP");
    }

    private boolean containsMessage(Throwable ex, String token) {
        Throwable cur = ex;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains(token)) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }
}
