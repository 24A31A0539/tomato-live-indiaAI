package com.tomatolive.tracking.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.tracking.api.dto.EtaPayload;
import com.tomatolive.tracking.api.dto.LocationPayload;
import com.tomatolive.tracking.api.dto.RiderTrackingPayload;
import com.tomatolive.tracking.api.dto.TrackingEvent;
import com.tomatolive.tracking.api.dto.TrackingRiderAssignedPayload;
import com.tomatolive.tracking.api.dto.TrackingSnapshotPayload;
import com.tomatolive.tracking.api.dto.TrackingStatusPayload;
import com.tomatolive.tracking.config.TrackingProperties;
import com.tomatolive.tracking.service.OrderTrackingRegistry.TrackedConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class OrderTrackingRegistryTest {

    @Mock private RedisMessageListenerContainer listenerContainer;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private TrackingHealthMonitor healthMonitor;

    private ObjectMapper objectMapper;
    private ExecutorService writerExecutor;
    private OrderTrackingRegistry registry;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        writerExecutor = Executors.newSingleThreadExecutor();
        TrackingProperties props = new TrackingProperties(
                15L, 1_800_000L, 10_000L, 2_000L, 15L,
                2, 10, 32, 1, 2, 100,
                100, 86_400L, 7_200L,
                1.3, 25.0, 900L, 300L, 120L, 100.0, 15L
        );
        lenient().when(healthMonitor.isRedisAvailable()).thenReturn(true);
        registry = new OrderTrackingRegistry(listenerContainer, redisTemplate, writerExecutor, objectMapper, props, healthMonitor);

        // Simulate Redis PUBSUB NUMSUB Lua script confirming subscription ready
        lenient().when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(Object[].class)))
                .thenReturn(1L);
    }

    @AfterEach
    void tearDown() {
        writerExecutor.shutdownNow();
    }

    @Test
    void delayedRiderAssignedCannotOverwriteOrRegressOrderStatus() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Instant t0 = Instant.now().minusSeconds(10);

        TrackedConnection conn = registry.register(orderId).connection();
        TrackingSnapshotPayload readySnapshot = new TrackingSnapshotPayload(
                orderId, OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING, t0,
                new TrackingSnapshotPayload.RestaurantCoords(UUID.randomUUID(), new BigDecimal("17.385"), new BigDecimal("78.486")),
                new TrackingSnapshotPayload.DeliveryCoords(new BigDecimal("17.395"), new BigDecimal("78.496")),
                null, new EtaPayload(600, 10, "HAVERSINE", t0), false, false
        );
        registry.finishSnapshotAndDrainBuffer(conn, "1000-0", readySnapshot, List.of(), false);
        assertThat(conn.lastStatusRank()).isEqualTo(TrackingEvent.statusRank(OrderStatus.READY));

        // 1. rider_assigned fires while client is still at READY (simulating delayed listener after PICKED_UP committed)
        String riderAssignedJson = objectMapper.writeValueAsString(new TrackingRiderAssignedPayload(
                orderId,
                DispatchStatus.ASSIGNED,
                new RiderTrackingPayload(riderId, true, new LocationPayload(new BigDecimal("17.386"), new BigDecimal("78.487"), t0.plusSeconds(1), false)),
                new EtaPayload(480, 8, "HAVERSINE", t0.plusSeconds(2)),
                t0.plusSeconds(2)
        ));
        JsonNode parsedAssigned = objectMapper.readTree(riderAssignedJson);
        assertThat(parsedAssigned.has("status")).isFalse();
        assertThat(parsedAssigned.has("status_rank")).isFalse();
        assertThat(parsedAssigned.has("payment_status")).isFalse();

        TrackingEvent assignedEv = registry.buildTrackingEvent("1001-0", "rider_assigned", riderAssignedJson);
        assertThat(assignedEv.status()).isNull();

        registry.deliverOrBuffer(conn, assignedEv);
        // Status rank stays strictly READY (3) — rider_assigned never touches status!
        assertThat(conn.lastStatusRank()).isEqualTo(TrackingEvent.statusRank(OrderStatus.READY));
        assertThat(conn.lastAssignedRiderId()).isEqualTo(riderId);

        // 2. Delayed PICKED_UP status arrives next -> transitions cleanly READY -> PICKED_UP (4)
        String pickedUpJson = objectMapper.writeValueAsString(new TrackingStatusPayload(
                orderId, OrderStatus.PICKED_UP, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                new EtaPayload(360, 6, "HAVERSINE", t0.plusSeconds(3)), t0.plusSeconds(3)
        ));
        registry.deliverOrBuffer(conn, registry.buildTrackingEvent("1002-0", "status", pickedUpJson));
        assertThat(conn.lastStatusRank()).isEqualTo(TrackingEvent.statusRank(OrderStatus.PICKED_UP));
        assertThat(conn.lastAssignedRiderId()).isEqualTo(riderId);

        // 3. Reversed order: stale READY status or late rider_assigned never regresses PICKED_UP (4)
        String staleReadyJson = objectMapper.writeValueAsString(new TrackingStatusPayload(
                orderId, OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.ASSIGNED, null, t0.plusSeconds(4)
        ));
        registry.deliverOrBuffer(conn, registry.buildTrackingEvent("1003-0", "status", staleReadyJson));
        assertThat(conn.lastStatusRank()).isEqualTo(TrackingEvent.statusRank(OrderStatus.PICKED_UP));

        // 4. After DELIVERED (5), delayed rider_assigned is ignored completely
        String deliveredJson = objectMapper.writeValueAsString(new TrackingStatusPayload(
                orderId, OrderStatus.DELIVERED, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                new EtaPayload(0, 0, "HAVERSINE", t0.plusSeconds(5)), t0.plusSeconds(5)
        ));
        registry.deliverOrBuffer(conn, registry.buildTrackingEvent("1004-0", "status", deliveredJson));
        assertThat(conn.lastStatusRank()).isEqualTo(TrackingEvent.statusRank(OrderStatus.DELIVERED));

        String lateAssignedJson = objectMapper.writeValueAsString(new TrackingRiderAssignedPayload(
                orderId, DispatchStatus.ASSIGNED,
                new RiderTrackingPayload(UUID.randomUUID(), true, null), null, t0.plusSeconds(6)
        ));
        registry.deliverOrBuffer(conn, registry.buildTrackingEvent("1005-0", "rider_assigned", lateAssignedJson));
        assertThat(conn.lastStatusRank()).isEqualTo(TrackingEvent.statusRank(OrderStatus.DELIVERED));
        assertThat(conn.lastAssignedRiderId()).isEqualTo(riderId);
    }

    @Test
    void enforcesPerOrderCapAndDetachesRedisTopicOnLastUnsubscribe() {
        UUID orderId = UUID.randomUUID();
        TrackedConnection c1 = registry.register(orderId).connection();
        TrackedConnection c2 = registry.register(orderId).connection();

        assertThatThrownBy(() -> registry.register(orderId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        registry.unregister(c1);
        assertThat(registry.openConnectionsForOrder(orderId)).isEqualTo(1);

        registry.unregister(c2);
        assertThat(registry.openConnectionsForOrder(orderId)).isZero();
        verify(listenerContainer).removeMessageListener(eq(registry), eq(new ChannelTopic("tracking:order:" + orderId)));
    }
}
