package com.tomatolive.support.service;

import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJobState;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import com.tomatolive.support.config.SupportProperties;
import com.tomatolive.support.domain.DelayConfidence;
import com.tomatolive.support.domain.DelayReason;
import com.tomatolive.support.domain.DelaySeverity;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DelayClassifierTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private DelayClassifier classifier;

    @BeforeEach
    void setUp() {
        SupportProperties props = new SupportProperties(
                "MOCK", 4, 8, null, null,
                new SupportProperties.DelayProperties(180, 180, 300, 1200, 180, 600, 1.5, 900, 60, 2700)
        );
        classifier = new DelayClassifier(props);
    }

    @Test
    void deliveredOrderIsNotDelayed() {
        SupportOrderSnapshot s = snapshot(OrderStatus.DELIVERED, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                NOW.minusSeconds(3600), List.of(), noPayment(), null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().delayed()).isFalse();
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.NONE);
        assertThat(res.opsAssessment().severity()).isEqualTo(DelaySeverity.INFO);
    }

    @Test
    void activeOrderBelowThresholdsReturnsNone() {
        List<SupportOrderSnapshot.StatusMilestone> history = List.of(
                new SupportOrderSnapshot.StatusMilestone(OrderStatus.PLACED, OrderStatus.ACCEPTED, "RESTAURANT", NOW.minusSeconds(120))
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.ACCEPTED, PaymentStatus.PAID, DispatchStatus.IDLE,
                NOW.minusSeconds(180), history, noPayment(), null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().delayed()).isFalse();
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.NONE);
        assertThat(res.opsAssessment().secondaryReasons()).isEmpty();
    }

    @Test
    void unpaidPendingCheckoutIsNotClassifiedAsPaymentFailure() {
        SupportOrderSnapshot.PaymentEvidence pay = new SupportOrderSnapshot.PaymentEvidence(
                0, null, null, null, null, false, 0, 0
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.PLACED, PaymentStatus.PENDING, DispatchStatus.IDLE,
                NOW.minusSeconds(300), List.of(), pay, null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().delayed()).isTrue();
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.PAYMENT_AWAITING_CUSTOMER);
        assertThat(res.customerView().summary()).doesNotContainIgnoringCase("provider failure");
    }

    @Test
    void failedPaymentAttemptIsClassifiedAsPaymentFailed() {
        SupportOrderSnapshot.PaymentEvidence pay = new SupportOrderSnapshot.PaymentEvidence(
                1, PaymentRecordStatus.FAILED, NOW.minusSeconds(120), null, NOW.minusSeconds(60), true, 1, 0
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.PLACED, PaymentStatus.FAILED, DispatchStatus.IDLE,
                NOW.minusSeconds(150), List.of(), pay, null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.PAYMENT_FAILED);
        assertThat(res.customerView().confidence()).isEqualTo(DelayConfidence.HIGH);
        assertThat(res.opsAssessment().secondaryReasons()).isEmpty();
    }

    @Test
    void pendingPaymentAttemptPastThresholdOnlyTriggersProcessingDelay() {
        SupportOrderSnapshot.PaymentEvidence pay = new SupportOrderSnapshot.PaymentEvidence(
                1, PaymentRecordStatus.PENDING, NOW.minusSeconds(240), null, null, false, 0, 0
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.PLACED, PaymentStatus.PENDING, DispatchStatus.IDLE,
                NOW.minusSeconds(250), List.of(), pay, null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.PAYMENT_PROCESSING_DELAY);
        assertThat(res.customerView().confidence()).isEqualTo(DelayConfidence.MEDIUM);
    }

    @Test
    void ignoredWebhookOnlyTriggersProcessingDelay() {
        SupportOrderSnapshot.PaymentEvidence pay = new SupportOrderSnapshot.PaymentEvidence(
                1, PaymentRecordStatus.PENDING, NOW.minusSeconds(30), null, null, false, 1, 1
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.PLACED, PaymentStatus.PENDING, DispatchStatus.IDLE,
                NOW.minusSeconds(60), List.of(), pay, null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.PAYMENT_PROCESSING_DELAY);
    }

    @Test
    void failedPriorAttemptPlusStalledPendingRetryProducesPrimaryAndSecondaryReasons() {
        SupportOrderSnapshot.PaymentEvidence pay = new SupportOrderSnapshot.PaymentEvidence(
                2, PaymentRecordStatus.PENDING, NOW.minusSeconds(240), null, NOW.minusSeconds(300), true, 1, 0
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.PLACED, PaymentStatus.PENDING, DispatchStatus.IDLE,
                NOW.minusSeconds(400), List.of(), pay, null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.PAYMENT_FAILED);
        assertThat(res.opsAssessment().secondaryReasons()).containsExactly(DelayReason.PAYMENT_PROCESSING_DELAY);
    }

    @Test
    void paidPlacedPastAcceptThresholdIsRestaurantPreparationDelay() {
        SupportOrderSnapshot.PaymentEvidence pay = new SupportOrderSnapshot.PaymentEvidence(
                1, PaymentRecordStatus.SUCCEEDED, NOW.minusSeconds(500), NOW.minusSeconds(400), null, false, 1, 0
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.PLACED, PaymentStatus.PAID, DispatchStatus.IDLE,
                NOW.minusSeconds(550), List.of(), pay, null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.RESTAURANT_PREPARATION_DELAY);
        assertThat(res.customerView().confidence()).isEqualTo(DelayConfidence.HIGH);
    }

    @Test
    void longAcceptedOrderIsRestaurantPreparationDelay() {
        List<SupportOrderSnapshot.StatusMilestone> history = List.of(
                new SupportOrderSnapshot.StatusMilestone(OrderStatus.PLACED, OrderStatus.ACCEPTED, "RESTAURANT", NOW.minusSeconds(1500))
        );
        SupportOrderSnapshot.PaymentEvidence pay = new SupportOrderSnapshot.PaymentEvidence(
                1, PaymentRecordStatus.SUCCEEDED, NOW.minusSeconds(1600), NOW.minusSeconds(1550), null, false, 1, 0
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.ACCEPTED, PaymentStatus.PAID, DispatchStatus.IDLE,
                NOW.minusSeconds(1650), history, pay, null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.RESTAURANT_PREPARATION_DELAY);
        assertThat(res.customerView().summary()).doesNotContainIgnoringCase("broke");
    }

    @Test
    void readyUnassignedWithExpiredOffersAndRetriesProducesNoRiderPrimaryAndAssignmentSecondary() {
        SupportOrderSnapshot.DispatchEvidence dispatch = new SupportOrderSnapshot.DispatchEvidence(
                DispatchJobState.SEARCHING, 4, 2, true, "NO_FRESH_RIDER", NOW.minusSeconds(400), null, NOW.minusSeconds(30)
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING,
                NOW.minusSeconds(1000), List.of(), noPayment(), dispatch,
                Map.of(DeliveryOfferStatus.EXPIRED, 3L, DeliveryOfferStatus.REJECTED, 1L),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
        assertThat(res.opsAssessment().secondaryReasons()).containsExactly(DelayReason.RIDER_ASSIGNMENT_DELAY);
        assertThat(res.customerView().summary())
                .doesNotContain("retry_count")
                .doesNotContain("NO_FRESH_RIDER")
                .doesNotContain("offer_round");
        assertThat(res.opsAssessment().severity()).isEqualTo(DelaySeverity.CRITICAL);
        assertThat(res.opsAssessment().metrics()).containsEntry("dispatch_retry_count", 4);
        assertThat(res.opsAssessment().metrics()).containsEntry("dispatch_last_error", "NO_FRESH_RIDER");
    }

    @Test
    void readyUnassignedWithMissingDispatchJobButExpiredOffersStillReportsNoRiderAvailable() {
        List<SupportOrderSnapshot.StatusMilestone> history = List.of(
                new SupportOrderSnapshot.StatusMilestone(OrderStatus.ACCEPTED, OrderStatus.READY, "RESTAURANT", NOW.minusSeconds(240))
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING,
                NOW.minusSeconds(900), history, noPayment(), null,
                Map.of(DeliveryOfferStatus.EXPIRED, 2L),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
        assertThat(res.opsAssessment().secondaryReasons()).containsExactly(DelayReason.RIDER_ASSIGNMENT_DELAY);
    }

    @Test
    void readyUnassignedWithActivePendingOffersIsRiderAssignmentDelay() {
        SupportOrderSnapshot.DispatchEvidence dispatch = new SupportOrderSnapshot.DispatchEvidence(
                DispatchJobState.OFFERED, 0, 1, false, null, NOW.minusSeconds(210), null, NOW.minusSeconds(10)
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.OFFERED,
                NOW.minusSeconds(800), List.of(), noPayment(), dispatch,
                Map.of(DeliveryOfferStatus.PENDING, 2L),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.RIDER_ASSIGNMENT_DELAY);
        assertThat(res.opsAssessment().secondaryReasons()).isEmpty();
    }

    @Test
    void assignedRiderWithStaleGpsAndTransitOverrunProducesPrimaryAndSecondary() {
        List<SupportOrderSnapshot.StatusMilestone> history = List.of(
                new SupportOrderSnapshot.StatusMilestone(OrderStatus.READY, OrderStatus.PICKED_UP, "RIDER", NOW.minusSeconds(1200))
        );
        SupportOrderSnapshot.RiderEvidence rider = new SupportOrderSnapshot.RiderEvidence(
                UUID.randomUUID(), true, true, "REDIS_LIVE",
                new BigDecimal("17.39"), new BigDecimal("78.49"), NOW.minusSeconds(120), 120L, false, 1.5
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.PICKED_UP, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                NOW.minusSeconds(1800), history, noPayment(), null, Map.of(), rider, 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.LOCATION_DATA_STALE);
        assertThat(res.customerView().confidence()).isEqualTo(DelayConfidence.HIGH);
        assertThat(res.opsAssessment().secondaryReasons()).containsExactly(DelayReason.RIDER_MOVEMENT_DELAY);
    }

    @Test
    void staleLocationWhenRedisUnavailableDowngradesConfidenceToMedium() {
        SupportOrderSnapshot.RiderEvidence rider = new SupportOrderSnapshot.RiderEvidence(
                UUID.randomUUID(), true, true, "POSTGRES_FALLBACK",
                new BigDecimal("17.39"), new BigDecimal("78.49"), NOW.minusSeconds(90), 90L, false, 1.5
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.PICKED_UP, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                NOW.minusSeconds(600), List.of(), noPayment(), null, Map.of(), rider, 600.0, false);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.LOCATION_DATA_STALE);
        assertThat(res.customerView().confidence()).isEqualTo(DelayConfidence.MEDIUM);
    }

    @Test
    void offlineRiderAndMissingLocationTimestampReportStaleHighConfidence() {
        SupportOrderSnapshot.RiderEvidence offline = new SupportOrderSnapshot.RiderEvidence(
                UUID.randomUUID(), true, false, "NONE", null, null, null, null, false, null
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                NOW.minusSeconds(600), List.of(), noPayment(), null, Map.of(), offline, 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.LOCATION_DATA_STALE);
        assertThat(res.customerView().confidence()).isEqualTo(DelayConfidence.HIGH);
    }

    @Test
    void readyAssignedPickupDelayReportsRiderMovementDelay() {
        SupportOrderSnapshot.DispatchEvidence dispatch = new SupportOrderSnapshot.DispatchEvidence(
                DispatchJobState.ASSIGNED, 0, 1, false, null, NOW.minusSeconds(900), NOW.minusSeconds(700), NOW.minusSeconds(700)
        );
        SupportOrderSnapshot.RiderEvidence rider = new SupportOrderSnapshot.RiderEvidence(
                UUID.randomUUID(), true, true, "REDIS_LIVE",
                new BigDecimal("17.39"), new BigDecimal("78.49"), NOW.minusSeconds(10), 10L, true, 1.5
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                NOW.minusSeconds(1200), List.of(), noPayment(), dispatch, Map.of(), rider, 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.RIDER_MOVEMENT_DELAY);
        assertThat(res.customerView().confidence()).isEqualTo(DelayConfidence.MEDIUM);
    }

    @Test
    void missingTimestampsAcrossLifecycleReportUnknownLowConfidence() {
        // Paid PLACED missing paid_at
        SupportOrderSnapshot.PaymentEvidence missingPaidAt = new SupportOrderSnapshot.PaymentEvidence(
                1, PaymentRecordStatus.SUCCEEDED, NOW.minusSeconds(500), null, null, false, 1, 0
        );
        assertThat(classifier.classify(snapshot(OrderStatus.PLACED, PaymentStatus.PAID, DispatchStatus.IDLE,
                NOW.minusSeconds(400), List.of(), missingPaidAt, null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true), NOW).customerView().reason())
                .isEqualTo(DelayReason.UNKNOWN);

        // ACCEPTED missing ACCEPTED history timestamp
        assertThat(classifier.classify(snapshot(OrderStatus.ACCEPTED, PaymentStatus.PAID, DispatchStatus.IDLE,
                NOW.minusSeconds(1500), List.of(), noPayment(), null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true), NOW).customerView().reason())
                .isEqualTo(DelayReason.UNKNOWN);

        // READY unassigned missing first_ready_at and READY history
        assertThat(classifier.classify(snapshot(OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING,
                NOW.minusSeconds(1000), List.of(), noPayment(), null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true), NOW).customerView().reason())
                .isEqualTo(DelayReason.UNKNOWN);

        // PICKED_UP missing PICKED_UP history past unknownSeconds
        SupportOrderSnapshot.RiderEvidence freshRider = new SupportOrderSnapshot.RiderEvidence(
                UUID.randomUUID(), true, true, "REDIS_LIVE",
                new BigDecimal("17.39"), new BigDecimal("78.49"), NOW.minusSeconds(5), 5L, true, 1.5
        );
        assertThat(classifier.classify(snapshot(OrderStatus.PICKED_UP, PaymentStatus.PAID, DispatchStatus.ASSIGNED,
                NOW.minusSeconds(3000), List.of(), noPayment(), null, Map.of(),
                freshRider, 600.0, true), NOW).customerView().reason())
                .isEqualTo(DelayReason.UNKNOWN);
    }

    @Test
    void overallAgeExceedingUnknownThresholdWithoutRuleMatchReturnsUnknownLow() {
        List<SupportOrderSnapshot.StatusMilestone> history = List.of(
                new SupportOrderSnapshot.StatusMilestone(OrderStatus.PLACED, OrderStatus.ACCEPTED, "RESTAURANT", NOW.minusSeconds(100))
        );
        SupportOrderSnapshot s = snapshot(OrderStatus.ACCEPTED, PaymentStatus.PAID, DispatchStatus.IDLE,
                NOW.minusSeconds(3000), history, noPayment(), null, Map.of(),
                SupportOrderSnapshot.RiderEvidence.unassigned(), 600.0, true);

        var res = classifier.classify(s, NOW);
        assertThat(res.customerView().delayed()).isTrue();
        assertThat(res.customerView().reason()).isEqualTo(DelayReason.UNKNOWN);
        assertThat(res.customerView().confidence()).isEqualTo(DelayConfidence.LOW);
    }

    private SupportOrderSnapshot.PaymentEvidence noPayment() {
        return new SupportOrderSnapshot.PaymentEvidence(1, PaymentRecordStatus.SUCCEEDED, NOW.minusSeconds(1000), NOW.minusSeconds(990), null, false, 1, 0);
    }

    private SupportOrderSnapshot snapshot(
            OrderStatus status,
            PaymentStatus paymentStatus,
            DispatchStatus dispatchStatus,
            Instant createdAt,
            List<SupportOrderSnapshot.StatusMilestone> history,
            SupportOrderSnapshot.PaymentEvidence payment,
            SupportOrderSnapshot.DispatchEvidence dispatch,
            Map<DeliveryOfferStatus, Long> offers,
            SupportOrderSnapshot.RiderEvidence rider,
            Double baselineSec,
            boolean redisAvailable
    ) {
        return new SupportOrderSnapshot(
                UUID.randomUUID(), UUID.randomUUID(), status, paymentStatus, dispatchStatus,
                createdAt, NOW, new BigDecimal("17.385"), new BigDecimal("78.486"),
                new BigDecimal("17.405"), new BigDecimal("78.506"),
                history, payment, dispatch, offers, rider, null, baselineSec, NOW, NOW, redisAvailable
        );
    }
}
