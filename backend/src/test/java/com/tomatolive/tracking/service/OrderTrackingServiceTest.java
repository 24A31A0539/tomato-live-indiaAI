package com.tomatolive.tracking.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderRepository.OrderOwnerProjection;
import com.tomatolive.order.repository.OrderRepository.OrderTrackingSnapshotRow;
import com.tomatolive.tracking.api.dto.TrackingStatusPayload;
import com.tomatolive.tracking.config.TrackingProperties;
import com.tomatolive.tracking.service.OrderTrackingService.ReplayPlan;
import com.tomatolive.tracking.service.OrderTrackingService.StreamBounds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderTrackingServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private StreamOperations<String, Object, Object> streamOps;
    @Mock private RedisMessageListenerContainer listenerContainer;
    @Mock private TrackingHealthMonitor healthMonitor;
    @Mock private PlatformTransactionManager txManager;

    private ObjectMapper objectMapper;
    private OrderTrackingService service;
    private UUID orderId;
    private UUID ownerUserId;
    private AuthenticatedUser owner;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        OrderTrackingRegistry registry = new OrderTrackingRegistry(
                listenerContainer,
                redisTemplate,
                Executors.newSingleThreadExecutor(),
                objectMapper,
                TrackingProperties.defaults(),
                healthMonitor
        );
        DispatchProperties dispatchProps = new DispatchProperties(
                true, true, true, 3, 5.0, 100, 30L, 60L, 5L, 10,
                "stream:dispatch:orders", "dispatch-workers"
        );
        service = new OrderTrackingService(
                orderRepository,
                registry,
                new HaversineEtaProvider(TrackingProperties.defaults()),
                redisTemplate,
                dispatchProps,
                healthMonitor,
                txManager
        );

        orderId = UUID.randomUUID();
        ownerUserId = UUID.randomUUID();
        owner = new AuthenticatedUser(
                ownerUserId, "c@example.com", "Cust", UserStatus.ACTIVE, true,
                Set.of(RoleName.CUSTOMER), UUID.randomUUID(), null, null
        );
        lenient().when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        lenient().when(redisTemplate.opsForStream()).thenReturn(streamOps);
    }

    @Test
    void rejectsCrossCustomerAndMissingOrderBeforeTouchingRedis() {
        UUID otherUserId = UUID.randomUUID();
        when(orderRepository.findOrderOwnerById(orderId)).thenReturn(Optional.of(new OrderOwnerProjection() {
            @Override public UUID getOrderId() { return orderId; }
            @Override public UUID getCustomerUserId() { return otherUserId; }
        }));

        assertThatThrownBy(() -> service.openStream(owner, orderId, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        when(orderRepository.findOrderOwnerById(orderId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.openStream(owner, orderId, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));

        verifyNoInteractions(listenerContainer, redisTemplate);
    }

    @Test
    void detectsReplayGapWhenLastEventIdEvictedOrStreamEmptyOrMalformed() {
        StreamBounds bounds = new StreamBounds("1000-0", "2000-0", false);

        ReplayPlan evicted = service.buildReplayPlan(orderId, "900-0", bounds, OrderStatus.READY);
        assertThat(evicted.replayGap()).isTrue();
        assertThat(evicted.events()).isEmpty();

        ReplayPlan aheadOfReset = service.buildReplayPlan(orderId, "3000-0", bounds, OrderStatus.READY);
        assertThat(aheadOfReset.replayGap()).isTrue();
        assertThat(aheadOfReset.events()).isEmpty();

        ReplayPlan emptyStream = service.buildReplayPlan(orderId, "1000-0", new StreamBounds(null, null, false), OrderStatus.READY);
        assertThat(emptyStream.replayGap()).isTrue();
        assertThat(emptyStream.events()).isEmpty();

        ReplayPlan malformed = service.buildReplayPlan(orderId, "bad-id", bounds, OrderStatus.READY);
        assertThat(malformed.replayGap()).isTrue();
        assertThat(malformed.events()).isEmpty();
    }

    @Test
    void replaysContiguousMilestonesStrictlyNewerThanLastEventId() throws Exception {
        StreamBounds bounds = new StreamBounds("1000-0", "1002-0", false);
        String accJson = objectMapper.writeValueAsString(new TrackingStatusPayload(
                orderId, OrderStatus.ACCEPTED, PaymentStatus.PAID, DispatchStatus.IDLE, null, Instant.now()
        ));
        String readyJson = objectMapper.writeValueAsString(new TrackingStatusPayload(
                orderId, OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING, null, Instant.now()
        ));

        MapRecord<String, Object, Object> r0 = StreamRecords.newRecord()
                .in(TrackingEventPublisher.milestonesKey(orderId))
                .withId(RecordId.of("1000-0"))
                .ofMap(Map.of("type", "status", "payload", accJson));
        MapRecord<String, Object, Object> r1 = StreamRecords.newRecord()
                .in(TrackingEventPublisher.milestonesKey(orderId))
                .withId(RecordId.of("1001-0"))
                .ofMap(Map.of("type", "status", "payload", readyJson));

        when(streamOps.range(eq(TrackingEventPublisher.milestonesKey(orderId)), any(Range.class)))
                .thenReturn(List.of(r0, r1));

        ReplayPlan plan = service.buildReplayPlan(orderId, "1000-0", bounds, OrderStatus.READY);
        assertThat(plan.replayGap()).isFalse();
        assertThat(plan.events()).hasSize(1);
        assertThat(plan.events().get(0).id()).isEqualTo("1001-0");
        assertThat(plan.events().get(0).status()).isEqualTo(OrderStatus.READY);
    }

    @Test
    void trackingEventPublisherHandlesRedisOutageWithoutThrowing() {
        when(redisTemplate.execute(any(), any(List.class), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("Redis unreachable"));
        TrackingEventPublisher publisher = new TrackingEventPublisher(
                redisTemplate, objectMapper, TrackingProperties.defaults(), healthMonitor
        );

        String id = publisher.publishStatus(new TrackingStatusPayload(
                orderId, OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING, null, Instant.now()
        ));
        assertThat(id).isNull();
    }

    @SuppressWarnings("unused")
    private OrderTrackingSnapshotRow sampleRow(OrderStatus status) {
        return new OrderTrackingSnapshotRow() {
            @Override public UUID getOrderId() { return orderId; }
            @Override public UUID getCustomerUserId() { return ownerUserId; }
            @Override public OrderStatus getStatus() { return status; }
            @Override public PaymentStatus getPaymentStatus() { return PaymentStatus.PAID; }
            @Override public DispatchStatus getDispatchStatus() { return DispatchStatus.IDLE; }
            @Override public Instant getUpdatedAt() { return Instant.now(); }
            @Override public UUID getRestaurantId() { return UUID.randomUUID(); }
            @Override public BigDecimal getRestaurantLat() { return new BigDecimal("17.385"); }
            @Override public BigDecimal getRestaurantLng() { return new BigDecimal("78.486"); }
            @Override public BigDecimal getDeliveryLat() { return new BigDecimal("17.395"); }
            @Override public BigDecimal getDeliveryLng() { return new BigDecimal("78.496"); }
            @Override public UUID getRiderId() { return null; }
            @Override public Boolean getRiderOnline() { return null; }
            @Override public BigDecimal getRiderLat() { return null; }
            @Override public BigDecimal getRiderLng() { return null; }
            @Override public Instant getRiderLocationAt() { return null; }
        };
    }
}
