package com.tomatolive.dispatch.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.dispatch.domain.OutboxEvent;
import com.tomatolive.dispatch.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Relays durable outbox_events rows to Redis Streams using FOR UPDATE SKIP LOCKED.
 *
 * Publishes claimed events with pipelined XADD commands and marks succeeded event IDs
 * PUBLISHED in a single batched UPDATE (never by order_id), so a generation N+1 event
 * inserted while generation N is in flight can never be accidentally marked PUBLISHED.
 */
@Component
@ConditionalOnProperty(name = "app.dispatch.outbox-relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int CLAIM_BATCH_SIZE = 50;

    private final OutboxEventRepository outboxEventRepository;
    private final StringRedisTemplate redisTemplate;
    private final DispatchProperties dispatchProperties;
    private final TransactionTemplate transactionTemplate;

    public OutboxRelay(
            OutboxEventRepository outboxEventRepository,
            StringRedisTemplate redisTemplate,
            DispatchProperties dispatchProperties,
            TransactionTemplate transactionTemplate
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.redisTemplate = redisTemplate;
        this.dispatchProperties = dispatchProperties;
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.outbox-poll-ms:150}")
    public void publishPendingEvents() {
        String streamKey = dispatchProperties.resolvedStreamKey();
        byte[] streamKeyBytes = streamKey.getBytes(StandardCharsets.UTF_8);
        int maxLoops = 20;

        for (int loop = 0; loop < maxLoops; loop++) {
            List<OutboxClaim> claimed = transactionTemplate.execute(status -> {
                List<OutboxEvent> rows = outboxEventRepository.claimDuePendingEvents(Instant.now(), CLAIM_BATCH_SIZE);
                return rows.stream()
                        .map(e -> new OutboxClaim(
                                e.getId(),
                                e.getEventType(),
                                e.getAggregateId(),
                                e.getEventGeneration(),
                                e.getPublishAttempts()
                        ))
                        .toList();
            });

            if (claimed == null || claimed.isEmpty()) {
                return;
            }

            publishBatch(streamKeyBytes, claimed);

            if (claimed.size() < CLAIM_BATCH_SIZE) {
                return;
            }
        }
    }

    void publishBatch(byte[] streamKeyBytes, List<OutboxClaim> claimed) {
        List<UUID> succeededIds = new ArrayList<>(claimed.size());
        List<FailedClaim> failedClaims = new ArrayList<>();

        try {
            List<Object> results = redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
                for (OutboxClaim event : claimed) {
                    Map<byte[], byte[]> fields = new LinkedHashMap<>(4);
                    fields.put("eventId".getBytes(StandardCharsets.UTF_8), event.id().toString().getBytes(StandardCharsets.UTF_8));
                    fields.put("eventType".getBytes(StandardCharsets.UTF_8), event.eventType().getBytes(StandardCharsets.UTF_8));
                    fields.put("orderId".getBytes(StandardCharsets.UTF_8), event.aggregateId().toString().getBytes(StandardCharsets.UTF_8));
                    fields.put("generation".getBytes(StandardCharsets.UTF_8), String.valueOf(event.generation()).getBytes(StandardCharsets.UTF_8));
                    connection.streamCommands().xAdd(StreamRecords.newRecord().in(streamKeyBytes).ofMap(fields));
                }
                return null;
            });

            for (int i = 0; i < claimed.size(); i++) {
                OutboxClaim event = claimed.get(i);
                Object result = (results != null && i < results.size()) ? results.get(i) : null;
                if (result instanceof RecordId) {
                    succeededIds.add(event.id());
                } else if (result instanceof Throwable err) {
                    failedClaims.add(new FailedClaim(event, err.getMessage()));
                } else if (result != null) {
                    // Some Redis serializers/mocks return raw string record IDs
                    succeededIds.add(event.id());
                } else {
                    failedClaims.add(new FailedClaim(event, "Redis pipeline returned null for XADD"));
                }
            }
        } catch (Exception ex) {
            log.warn("Redis XADD pipeline failed for batch of {} outbox event(s); falling back to per-event publish: {}",
                    claimed.size(), ex.getMessage());
            publishIndividuallyFallback(streamKeyBytes, claimed, succeededIds, failedClaims);
        }

        if (!succeededIds.isEmpty()) {
            Instant publishedAt = Instant.now();
            transactionTemplate.executeWithoutResult(status ->
                    outboxEventRepository.markPublishedByIds(succeededIds, publishedAt));
        }

        for (FailedClaim failed : failedClaims) {
            recordFailure(failed.event(), failed.error());
        }
    }

    private void publishIndividuallyFallback(
            byte[] streamKeyBytes,
            List<OutboxClaim> claimed,
            List<UUID> succeededIds,
            List<FailedClaim> failedClaims
    ) {
        String streamKey = new String(streamKeyBytes, StandardCharsets.UTF_8);
        for (OutboxClaim event : claimed) {
            try {
                redisTemplate.opsForStream().add(StreamRecords.newRecord()
                        .in(streamKey)
                        .ofMap(Map.of(
                                "eventId", event.id().toString(),
                                "eventType", event.eventType(),
                                "orderId", event.aggregateId().toString(),
                                "generation", String.valueOf(event.generation())
                        )));
                succeededIds.add(event.id());
            } catch (Exception ex) {
                failedClaims.add(new FailedClaim(event, ex.getMessage()));
            }
        }
    }

    private void recordFailure(OutboxClaim event, String errorMessage) {
        long backoffSeconds = Math.min(30L, 1L << Math.min(event.publishAttempts(), 5));
        Instant nextAvailable = Instant.now().plusSeconds(backoffSeconds);
        log.warn("Failed to publish outbox event {} (order={}, gen={}, attempt={}): {}",
                event.id(), event.aggregateId(), event.generation(), event.publishAttempts() + 1, errorMessage);

        transactionTemplate.executeWithoutResult(status ->
                outboxEventRepository.findById(event.id()).ifPresent(row -> {
                    row.recordPublishFailure(errorMessage, nextAvailable);
                    outboxEventRepository.saveAndFlush(row);
                }));
    }

    private record FailedClaim(OutboxClaim event, String error) {
    }

    record OutboxClaim(
            UUID id,
            String eventType,
            UUID aggregateId,
            long generation,
            int publishAttempts
    ) {
    }
}
