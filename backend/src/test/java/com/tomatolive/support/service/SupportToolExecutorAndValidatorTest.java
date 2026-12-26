package com.tomatolive.support.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJobState;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import com.tomatolive.support.config.SupportProperties;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import com.tomatolive.tracking.api.dto.EtaPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SupportToolExecutorAndValidatorTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private SupportOrderDataService dataService;
    private SupportToolExecutor executor;
    private SupportAnswerValidator validator;
    private UUID orderId;
    private UUID customerId;
    private UUID victimOrderId;
    private UUID riderId;
    private SupportOrderSnapshot snapshot;

    @BeforeEach
    void setUp() {
        dataService = mock(SupportOrderDataService.class);
        OrderRepository orderRepository = mock(OrderRepository.class);
        SupportProperties props = new SupportProperties("MOCK", 4, 8, null, null, null);
        executor = new SupportToolExecutor(dataService, new DelayClassifier(props), orderRepository, new ObjectMapper().findAndRegisterModules());
        validator = new SupportAnswerValidator();

        orderId = UUID.randomUUID();
        customerId = UUID.randomUUID();
        victimOrderId = UUID.randomUUID();
        riderId = UUID.randomUUID();

        SupportOrderSnapshot.DispatchEvidence dispatch = new SupportOrderSnapshot.DispatchEvidence(
                DispatchJobState.SEARCHING, 5, 3, true, "SECRET_INTERNAL_DISPATCH_ERR", NOW.minusSeconds(400), null, NOW
        );
        snapshot = new SupportOrderSnapshot(
                orderId, UUID.randomUUID(), OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING,
                NOW.minusSeconds(900), NOW, new BigDecimal("17.385"), new BigDecimal("78.486"),
                new BigDecimal("17.405"), new BigDecimal("78.506"),
                List.of(),
                new SupportOrderSnapshot.PaymentEvidence(1, PaymentRecordStatus.SUCCEEDED, NOW.minusSeconds(900), NOW.minusSeconds(890), null, false, 1, 0),
                dispatch,
                Map.of(DeliveryOfferStatus.EXPIRED, 4L),
                SupportOrderSnapshot.RiderEvidence.unassigned(),
                new EtaPayload(900L, 15L, "HAVERSINE", NOW),
                600.0,
                NOW, NOW, true
        );
        when(dataService.loadSnapshot(eq(orderId), any())).thenReturn(Optional.of(snapshot));
    }

    @Test
    void injectedOrderIdAndCustomerIdArgumentsCannotOverridePinnedContext() {
        var session = executor.newSession(customerId, orderId, true, false, NOW);
        String out = executor.execute(session, SupportToolExecutor.TOOL_GET_ORDER_STATUS,
                "{\"order_id\":\"" + victimOrderId + "\",\"customer_id\":\"" + UUID.randomUUID() + "\"}");

        assertThat(out).contains(orderId.toString());
        assertThat(out).doesNotContain(victimOrderId.toString());
    }

    @Test
    void unknownOrDisallowedToolsAreRejected() {
        var nonDelaySession = executor.newSession(customerId, orderId, false, false, NOW);
        assertThat(executor.execute(nonDelaySession, "drop_orders_table", "{}")).contains("TOOL_NOT_ALLOWED");
        assertThat(executor.execute(nonDelaySession, SupportToolExecutor.TOOL_CLASSIFY_DELAY, "{}")).contains("TOOL_NOT_ALLOWED");
        assertThat(executor.toolSchemas(nonDelaySession))
                .extracting(m -> m.get("name"))
                .containsExactly(SupportToolExecutor.TOOL_GET_ORDER_STATUS, SupportToolExecutor.TOOL_GET_RIDER_TRACKING);
    }

    @Test
    void riderTrackingToolOmitsRiderIdAndRawCoordinates() {
        SupportOrderSnapshot assigned = new SupportOrderSnapshot(
                orderId, UUID.randomUUID(), OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                NOW.minusSeconds(900), NOW, new BigDecimal("17.385"), new BigDecimal("78.486"),
                new BigDecimal("17.405"), new BigDecimal("78.506"),
                List.of(), snapshot.payment(), null, Map.of(),
                new SupportOrderSnapshot.RiderEvidence(riderId, true, true, "REDIS_LIVE",
                        new BigDecimal("17.391234"), new BigDecimal("78.491234"), NOW.minusSeconds(10), 10L, true, 1.8),
                new EtaPayload(900L, 15L, "HAVERSINE", NOW),
                600.0, NOW, NOW, true
        );
        when(dataService.loadSnapshot(eq(orderId), any())).thenReturn(Optional.of(assigned));

        var session = executor.newSession(customerId, orderId, false, false, NOW);
        String out = executor.execute(session, SupportToolExecutor.TOOL_GET_RIDER_TRACKING, "{}");

        assertThat(out).contains("Assigned Rider");
        assertThat(out)
                .doesNotContain(riderId.toString())
                .doesNotContain("17.391234")
                .doesNotContain("78.491234")
                .doesNotContain("\"latitude\"")
                .doesNotContain("\"longitude\"")
                .doesNotContain("\"rider_id\"");
    }

    @Test
    void delayToolStripsAllInternalOpsDiagnosticsBeforeReturningToLlm() {
        var session = executor.newSession(customerId, orderId, true, false, NOW);
        String out = executor.execute(session, SupportToolExecutor.TOOL_CLASSIFY_DELAY, "{}");

        assertThat(out).contains("NO_RIDER_AVAILABLE");
        assertThat(out)
                .doesNotContain("SECRET_INTERNAL_DISPATCH_ERR")
                .doesNotContain("retry_count")
                .doesNotContain("offer_round")
                .doesNotContain("needs_attention")
                .doesNotContain("recommended_action_ops");
        assertThat(session.opsDelayAssessment()).isNotNull();
        assertThat(session.opsDelayAssessment().metrics()).containsEntry("dispatch_retry_count", 5);
    }

    @Test
    void validatorRejectsEarlierLaterNaturalLanguageEtaAndUnsupportedClaims() {
        // Valid matching wording + ETA within ±2 min
        assertThat(validator.validate("Your order is currently READY and estimated arrival is about 16 minutes.", snapshot).valid()).isTrue();

        // Later status & natural language
        assertThat(validator.validate("Your order was just delivered!", snapshot).valid()).isFalse();
        assertThat(validator.validate("Your order has arrived!", snapshot).valid()).isFalse();
        assertThat(validator.validate("Your order is on the way to your house.", snapshot).valid()).isFalse();
        assertThat(validator.validate("Your order is out for delivery.", snapshot).valid()).isFalse();

        // Earlier status & natural language
        assertThat(validator.validate("Your order is still preparing at the restaurant.", snapshot).valid()).isFalse();
        assertThat(validator.validate("Your order is currently PLACED and waiting for the restaurant to accept.", snapshot).valid()).isFalse();

        // Bidirectional check when DELIVERED
        SupportOrderSnapshot delivered = new SupportOrderSnapshot(
                orderId, UUID.randomUUID(), OrderStatus.DELIVERED, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                NOW.minusSeconds(1800), NOW, null, null, null, null,
                List.of(), snapshot.payment(), null, Map.of(), SupportOrderSnapshot.RiderEvidence.unassigned(),
                new EtaPayload(0L, 0L, "HAVERSINE", NOW), null, NOW, null, true
        );
        assertThat(validator.validate("Your order is currently PLACED.", delivered).valid()).isFalse();
        assertThat(validator.validate("Your order is currently READY.", delivered).valid()).isFalse();
        assertThat(validator.validate("Your order will arrive in 10 minutes.", delivered).valid()).isFalse();

        // Contradictory numeric ETA when active
        assertThat(validator.validate("Your order will arrive in 5 minutes.", snapshot).valid()).isFalse();
        assertThat(validator.validate("Your order will arrive in 30 minutes.", snapshot).valid()).isFalse();

        // Unsupported cause, payment contradiction, internal leak
        assertThat(validator.validate("Your order is delayed due to a heavy traffic jam.", snapshot).valid()).isFalse();
        assertThat(validator.validate("Your payment failed earlier.", snapshot).valid()).isFalse();
        assertThat(validator.validate("Internal retry_count is 5.", snapshot).valid()).isFalse();
    }
}
