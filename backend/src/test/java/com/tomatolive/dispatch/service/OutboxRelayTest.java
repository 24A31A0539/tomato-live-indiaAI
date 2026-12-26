package com.tomatolive.dispatch.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.dispatch.domain.OutboxEvent;
import com.tomatolive.dispatch.domain.OutboxStatus;
import com.tomatolive.dispatch.repository.OutboxEventRepository;
import com.tomatolive.dispatch.service.OutboxRelay.OutboxClaim;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {

    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private StreamOperations<String, Object, Object> streamOps;
    @Mock private TransactionTemplate transactionTemplate;
    @Mock private TransactionStatus transactionStatus;

    private OutboxRelay relay;
    private byte[] streamKeyBytes;

    @BeforeEach
    void setUp() {
        DispatchProperties props = new DispatchProperties(
                true, true, true, 3, 5.0, 100, 30L, 60L, 5L, 10,
                "stream:dispatch:orders", "dispatch-workers", 4, 1000L
        );
        relay = new OutboxRelay(outboxEventRepository, redisTemplate, props, transactionTemplate);
        streamKeyBytes = "stream:dispatch:orders".getBytes(StandardCharsets.UTF_8);

        lenient().doAnswer(inv -> {
            Consumer<TransactionStatus> cb = inv.getArgument(0);
            cb.accept(transactionStatus);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchesMarkPublishedOnlyForSucceededEventsOnPartialPipelineFailure() {
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        UUID id3 = UUID.randomUUID();
        UUID order2 = UUID.randomUUID();
        OutboxEvent failedRow = OutboxEvent.orderReady(order2, 2L, Instant.now());

        List<OutboxClaim> claims = List.of(
                new OutboxClaim(id1, "ORDER_READY", UUID.randomUUID(), 1L, 0),
                new OutboxClaim(id2, "ORDER_READY", order2, 2L, 0),
                new OutboxClaim(id3, "ORDER_READY", UUID.randomUUID(), 1L, 0)
        );

        when(redisTemplate.executePipelined(any(RedisCallback.class)))
                .thenReturn(List.of(
                        RecordId.of("1-0"),
                        new RuntimeException("ERR temporary stream write failure"),
                        RecordId.of("2-0")
                ));
        when(outboxEventRepository.findById(id2)).thenReturn(Optional.of(failedRow));

        relay.publishBatch(streamKeyBytes, claims);

        ArgumentCaptor<Collection<UUID>> idsCap = ArgumentCaptor.forClass(Collection.class);
        verify(outboxEventRepository, times(1)).markPublishedByIds(idsCap.capture(), any(Instant.class));
        assertThat(idsCap.getValue()).containsExactlyInAnyOrder(id1, id3);

        // Failed row stays PENDING with incremented attempts and backoff
        assertThat(failedRow.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(failedRow.getPublishAttempts()).isEqualTo(1);
        assertThat(failedRow.getLastError()).contains("temporary stream write failure");
        verify(outboxEventRepository).saveAndFlush(failedRow);
    }

    @Test
    @SuppressWarnings("unchecked")
    void fallsBackToPerEventPublishWhenPipelineThrows() {
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        OutboxEvent failedRow = OutboxEvent.orderReady(UUID.randomUUID(), 1L, Instant.now());

        when(redisTemplate.executePipelined(any(RedisCallback.class)))
                .thenThrow(new RuntimeException("Pipeline broken"));
        when(redisTemplate.opsForStream()).thenReturn(streamOps);
        when(streamOps.add(any(MapRecord.class)))
                .thenReturn(RecordId.of("10-0"))
                .thenThrow(new RuntimeException("Redis down"));
        when(outboxEventRepository.findById(id2)).thenReturn(Optional.of(failedRow));

        relay.publishBatch(streamKeyBytes, List.of(
                new OutboxClaim(id1, "ORDER_READY", UUID.randomUUID(), 1L, 0),
                new OutboxClaim(id2, "ORDER_READY", UUID.randomUUID(), 1L, 0)
        ));

        ArgumentCaptor<Collection<UUID>> idsCap = ArgumentCaptor.forClass(Collection.class);
        verify(outboxEventRepository).markPublishedByIds(idsCap.capture(), any(Instant.class));
        assertThat(idsCap.getValue()).containsExactly(id1);
        assertThat(failedRow.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(failedRow.getPublishAttempts()).isEqualTo(1);
    }
}
