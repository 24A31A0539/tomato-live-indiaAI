package com.tomatolive.dispatch.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.dispatch.service.DispatchTransactionalService.BatchOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStreamCommands;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DispatchStreamConsumerTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private StreamOperations<String, Object, Object> streamOps;
    @Mock private DispatchService dispatchService;

    private DispatchStreamConsumer consumer;

    @BeforeEach
    void setUp() {
        DispatchProperties props = new DispatchProperties(
                true, true, true, 3, 5.0, 100, 30L, 60L, 5L, 10,
                "stream:dispatch:orders", "dispatch-workers", 4, 1000L
        );
        consumer = new DispatchStreamConsumer(redisTemplate, dispatchService, props);
        lenient().when(redisTemplate.opsForStream()).thenReturn(streamOps);
    }

    @Test
    void acknowledgesAfterSuccessDuplicateAndMalformedButLeavesFailuresUnacked() {
        UUID okOrder = UUID.randomUUID();
        UUID dupOrder = UUID.randomUUID();
        UUID failOrder = UUID.randomUUID();

        MapRecord<String, Object, Object> okRec = StreamRecords.newRecord()
                .in("stream:dispatch:orders")
                .withId(RecordId.of("1-0"))
                .ofMap(Map.of("orderId", okOrder.toString(), "generation", "1"));
        MapRecord<String, Object, Object> dupRec = StreamRecords.newRecord()
                .in("stream:dispatch:orders")
                .withId(RecordId.of("2-0"))
                .ofMap(Map.of("orderId", dupOrder.toString(), "generation", "1"));
        MapRecord<String, Object, Object> badRec = StreamRecords.newRecord()
                .in("stream:dispatch:orders")
                .withId(RecordId.of("3-0"))
                .ofMap(Map.of("orderId", "not-a-uuid", "generation", "abc"));
        MapRecord<String, Object, Object> failRec = StreamRecords.newRecord()
                .in("stream:dispatch:orders")
                .withId(RecordId.of("4-0"))
                .ofMap(Map.of("orderId", failOrder.toString(), "generation", "2"));

        when(dispatchService.processOrderReady(okOrder, 1L)).thenReturn(BatchOutcome.OFFERS_CREATED);
        when(dispatchService.processOrderReady(dupOrder, 1L)).thenReturn(BatchOutcome.SKIP_ALREADY_OFFERED);
        when(dispatchService.processOrderReady(failOrder, 2L)).thenThrow(new RuntimeException("DB hiccup"));

        consumer.processMessages("stream:dispatch:orders", "dispatch-workers",
                List.of(okRec, dupRec, badRec, failRec));

        verify(streamOps).acknowledge(eq("stream:dispatch:orders"), eq("dispatch-workers"), eq(RecordId.of("1-0")));
        verify(streamOps).acknowledge(eq("stream:dispatch:orders"), eq("dispatch-workers"), eq(RecordId.of("2-0")));
        verify(streamOps).acknowledge(eq("stream:dispatch:orders"), eq("dispatch-workers"), eq(RecordId.of("3-0")));
        // Failure MUST NOT be XACKed so reclaimStalledMessages can retry it
        verify(streamOps, never()).acknowledge(eq("stream:dispatch:orders"), eq("dispatch-workers"), eq(RecordId.of("4-0")));
        verify(dispatchService, never()).processOrderReady(any(), eq(0L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void startsFourParallelWorkersWithUniqueConsumerNames() throws Exception {
        RedisConnection conn = mock(RedisConnection.class);
        RedisStreamCommands streamCmds = mock(RedisStreamCommands.class);
        when(conn.streamCommands()).thenReturn(streamCmds);
        when(redisTemplate.execute(any(RedisCallback.class))).thenAnswer(inv -> {
            RedisCallback<Object> cb = inv.getArgument(0);
            return cb.doInRedis(conn);
        });

        Set<String> consumerNames = ConcurrentHashMap.newKeySet();
        CountDownLatch allFourSeen = new CountDownLatch(4);
        when(streamOps.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenAnswer(inv -> {
                    Consumer c = inv.getArgument(0);
                    if (consumerNames.add(c.getName())) {
                        allFourSeen.countDown();
                    }
                    return List.of();
                });

        consumer.onStartup();
        try {
            boolean seen = allFourSeen.await(5, TimeUnit.SECONDS);
            assertThat(seen).isTrue();
            assertThat(consumerNames).hasSize(4);
        } finally {
            consumer.shutdown();
        }
    }
}
