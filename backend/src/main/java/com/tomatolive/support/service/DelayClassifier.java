package com.tomatolive.support.service;

import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJobState;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import com.tomatolive.support.api.dto.CustomerDelayView;
import com.tomatolive.support.config.SupportProperties;
import com.tomatolive.support.domain.DelayConfidence;
import com.tomatolive.support.domain.DelayReason;
import com.tomatolive.support.domain.DelaySeverity;
import com.tomatolive.support.domain.OpsDelayAssessment;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic, evidence-based delay classifier using ONLY fields that actually exist
 * in PostgreSQL (V2, V5–V8) and separately timestamped Redis rider location metadata.
 *
 * Guarantees:
 * - Evaluates independent delay signals so genuinely simultaneous conditions produce secondary reasons.
 * - Preserves agreed primary-reason priority explicitly via ranking.
 * - Never manufactures secondary reasons from unrelated/resolved conditions.
 * - Never assumes a persisted initial ETA at pickup (none exists in the schema).
 * - Never claims traffic congestion, weather, or specific kitchen failures.
 * - Reports UNKNOWN with LOW confidence whenever evidence is missing or inconclusive.
 * - Thresholds are configurable operational heuristics, NOT guaranteed SLAs.
 */
@Service
public class DelayClassifier {

    private static final double DESTINATION_ARRIVAL_KM = 0.3;

    private static final List<DelayReason> PRIORITY_ORDER = List.of(
            DelayReason.PAYMENT_FAILED,
            DelayReason.PAYMENT_PROCESSING_DELAY,
            DelayReason.PAYMENT_AWAITING_CUSTOMER,
            DelayReason.RESTAURANT_PREPARATION_DELAY,
            DelayReason.NO_RIDER_AVAILABLE,
            DelayReason.RIDER_ASSIGNMENT_DELAY,
            DelayReason.LOCATION_DATA_STALE,
            DelayReason.RIDER_MOVEMENT_DELAY,
            DelayReason.UNKNOWN,
            DelayReason.NONE
    );

    private final SupportProperties properties;

    public DelayClassifier(SupportProperties properties) {
        this.properties = properties;
    }

    public ClassificationResult classify(SupportOrderSnapshot snapshot, Instant now) {
        SupportProperties.DelayProperties cfg = properties.resolvedDelay();

        if (snapshot.status() == OrderStatus.DELIVERED) {
            return buildResult(
                    snapshot,
                    false,
                    DelayReason.NONE,
                    List.of(),
                    DelayConfidence.HIGH,
                    DelaySeverity.INFO,
                    "Your order has already been delivered.",
                    List.of("Order status is DELIVERED."),
                    "No action required.",
                    Map.of("seconds_since_order_created", secondsBetween(snapshot.orderCreatedAt(), now)),
                    now
            );
        }

        if (snapshot.status() == OrderStatus.CANCELLED) {
            String summary = snapshot.paymentStatus() == PaymentStatus.PAID
                    ? "Your order has been cancelled. Payment was captured (PAID); manual refund review is required."
                    : "Your order has been cancelled.";
            return buildResult(
                    snapshot,
                    false,
                    DelayReason.NONE,
                    List.of(),
                    DelayConfidence.HIGH,
                    DelaySeverity.INFO,
                    summary,
                    List.of("Order status is CANCELLED."),
                    snapshot.paymentStatus() == PaymentStatus.PAID
                            ? "Review captured payment for manual refund."
                            : "No action required.",
                    Map.of("seconds_since_order_created", secondsBetween(snapshot.orderCreatedAt(), now)),
                    now
            );
        }

        List<Candidate> matches = new ArrayList<>();
        List<String> evidence = new ArrayList<>();
        Map<String, Object> metrics = new LinkedHashMap<>();

        long sinceCreated = secondsBetween(snapshot.orderCreatedAt(), now);
        metrics.put("seconds_since_order_created", sinceCreated);
        metrics.put("redis_available", snapshot.redisAvailable());
        metrics.put("location_source", snapshot.rider().locationSource());

        if (snapshot.rider().locationAgeSeconds() != null) {
            metrics.put("rider_location_age_seconds", snapshot.rider().locationAgeSeconds());
        }
        if (snapshot.dispatch() != null) {
            metrics.put("dispatch_state", snapshot.dispatch().state().name());
            metrics.put("dispatch_retry_count", snapshot.dispatch().retryCount());
            metrics.put("dispatch_offer_round", snapshot.dispatch().offerRound());
            metrics.put("dispatch_needs_attention", snapshot.dispatch().needsAttention());
            if (snapshot.dispatch().lastError() != null) {
                metrics.put("dispatch_last_error", snapshot.dispatch().lastError());
            }
        }
        long pendingOffers = snapshot.offerCount(DeliveryOfferStatus.PENDING);
        long rejectedOffers = snapshot.offerCount(DeliveryOfferStatus.REJECTED);
        long expiredOffers = snapshot.offerCount(DeliveryOfferStatus.EXPIRED);
        metrics.put("offers_pending", pendingOffers);
        metrics.put("offers_rejected", rejectedOffers);
        metrics.put("offers_expired", expiredOffers);

        SupportOrderSnapshot.PaymentEvidence pay = snapshot.payment();
        metrics.put("payment_attempt_count", pay.attemptCount());
        metrics.put("webhook_event_count", pay.webhookEventCount());
        metrics.put("ignored_webhook_event_count", pay.ignoredWebhookEventCount());

        // 1. Payment signals (evaluated independently so failed prior attempt + stalled pending retry both surface)
        if (snapshot.status() == OrderStatus.PLACED && snapshot.paymentStatus() != PaymentStatus.PAID) {
            boolean explicitFailure = snapshot.paymentStatus() == PaymentStatus.FAILED
                    || pay.latestStatus() == PaymentRecordStatus.FAILED
                    || pay.anyFailedAttempt();

            boolean hasPendingAttempt = pay.latestStatus() == PaymentRecordStatus.PENDING
                    && pay.latestAttemptCreatedAt() != null;
            long pendingAttemptAge = hasPendingAttempt
                    ? secondsBetween(pay.latestAttemptCreatedAt(), now)
                    : 0L;
            boolean hasIgnoredWebhook = pay.ignoredWebhookEventCount() > 0;
            boolean processingIssue = hasIgnoredWebhook
                    || (hasPendingAttempt && pendingAttemptAge >= cfg.resolvedPaymentProcessingSeconds());

            if (explicitFailure) {
                evidence.add("Confirmed failed payment attempt recorded in PostgreSQL (attempt_count="
                        + pay.attemptCount() + ").");
                matches.add(new Candidate(
                        DelayReason.PAYMENT_FAILED,
                        DelayConfidence.HIGH,
                        DelaySeverity.WARNING,
                        "Your latest payment attempt failed, so the order cannot move forward until payment succeeds.",
                        "Confirm failed payment webhook/attempt details; customer must retry payment."
                ));
            }
            if (processingIssue) {
                metrics.put("payment_pending_attempt_age_seconds", pendingAttemptAge);
                evidence.add("Payment status is " + snapshot.paymentStatus() + " with pending_attempt_age="
                        + pendingAttemptAge + "s and ignored_webhook_events=" + pay.ignoredWebhookEventCount() + ".");
                matches.add(new Candidate(
                        DelayReason.PAYMENT_PROCESSING_DELAY,
                        DelayConfidence.MEDIUM,
                        DelaySeverity.WARNING,
                        "Your payment confirmation is still pending. Please check your payment status or try again if no amount was deducted.",
                        "Inspect payment_webhook_events and payment gateway reconciliation for this order."
                ));
            }
            if (!explicitFailure && !processingIssue && sinceCreated >= cfg.resolvedPaymentPendingSeconds()) {
                evidence.add("Order has been PLACED with payment_status=PENDING for " + sinceCreated
                        + "s with no failed payment attempts or webhook errors.");
                matches.add(new Candidate(
                        DelayReason.PAYMENT_AWAITING_CUSTOMER,
                        DelayConfidence.HIGH,
                        DelaySeverity.INFO,
                        "Your order has not been paid yet, so the restaurant has not started preparing it.",
                        "No provider failure detected; awaiting customer payment completion."
                ));
            }
        }

        // 2. Restaurant acceptance / preparation checks (heuristic elapsed time only)
        if (snapshot.status() == OrderStatus.PLACED && snapshot.paymentStatus() == PaymentStatus.PAID) {
            Instant paidAnchor = pay.paidAt();
            if (paidAnchor != null) {
                long sincePaid = secondsBetween(paidAnchor, now);
                metrics.put("seconds_since_paid", sincePaid);
                if (sincePaid >= cfg.resolvedAcceptSeconds()) {
                    evidence.add("Order is PAID and still PLACED " + sincePaid + "s after payments.paid_at.");
                    matches.add(new Candidate(
                            DelayReason.RESTAURANT_PREPARATION_DELAY,
                            DelayConfidence.HIGH,
                            DelaySeverity.WARNING,
                            "Your order has been paid and is waiting for the restaurant to confirm it.",
                            "Contact restaurant to check acceptance queue."
                    ));
                }
            } else {
                evidence.add("Order is PAID and PLACED, but payments.paid_at is missing.");
                if (sinceCreated >= cfg.resolvedAcceptSeconds()) {
                    matches.add(new Candidate(
                            DelayReason.UNKNOWN,
                            DelayConfidence.LOW,
                            DelaySeverity.INFO,
                            "We cannot determine the exact cause of the delay from the currently available data.",
                            "Inspect payments.paid_at integrity for paid PLACED order."
                    ));
                }
            }
        } else if (snapshot.status() == OrderStatus.ACCEPTED) {
            Instant acceptedAt = snapshot.statusTimestamp(OrderStatus.ACCEPTED);
            if (acceptedAt != null) {
                long sinceAccepted = secondsBetween(acceptedAt, now);
                metrics.put("seconds_in_current_status", sinceAccepted);
                if (sinceAccepted >= cfg.resolvedPrepSeconds()) {
                    evidence.add("Order has been ACCEPTED for " + sinceAccepted + "s without moving to READY.");
                    matches.add(new Candidate(
                            DelayReason.RESTAURANT_PREPARATION_DELAY,
                            DelayConfidence.HIGH,
                            DelaySeverity.WARNING,
                            "Your order is still being prepared at the restaurant longer than usual.",
                            "Check with restaurant on preparation progress."
                    ));
                }
            } else {
                evidence.add("Order is ACCEPTED but order_status_history has no ACCEPTED timestamp.");
                if (sinceCreated >= cfg.resolvedPrepSeconds()) {
                    matches.add(new Candidate(
                            DelayReason.UNKNOWN,
                            DelayConfidence.LOW,
                            DelaySeverity.INFO,
                            "We cannot determine the exact cause of the delay from the currently available data.",
                            "Missing ACCEPTED history timestamp; verify order_status_history."
                    ));
                }
            }
        }

        // 3. Dispatch / rider availability checks when READY & unassigned (evaluates both exhausted supply & elapsed assignment wait)
        if (snapshot.status() == OrderStatus.READY && !snapshot.rider().assigned()) {
            SupportOrderSnapshot.DispatchEvidence dispatch = snapshot.dispatch();
            Instant readyAt = (dispatch != null && dispatch.firstReadyAt() != null)
                    ? dispatch.firstReadyAt()
                    : snapshot.statusTimestamp(OrderStatus.READY);
            if (readyAt != null) {
                long sinceReady = secondsBetween(readyAt, now);
                metrics.put("seconds_in_current_status", sinceReady);

                boolean dispatchExhausted = dispatch != null && (
                        dispatch.needsAttention()
                                || (dispatch.state() == DispatchJobState.SEARCHING
                                && dispatch.retryCount() >= 2
                                && pendingOffers == 0)
                );
                boolean offersExhausted = (rejectedOffers + expiredOffers >= 2) && pendingOffers == 0;

                if (dispatchExhausted || offersExhausted) {
                    DelaySeverity severity = (dispatch != null && dispatch.needsAttention())
                            ? DelaySeverity.CRITICAL
                            : DelaySeverity.WARNING;
                    evidence.add("Order is READY and unassigned (" + sinceReady + "s); dispatch_present="
                            + (dispatch != null) + ", rejected=" + rejectedOffers + ", expired=" + expiredOffers
                            + (dispatch != null
                            ? ", retry_count=" + dispatch.retryCount() + ", offer_round=" + dispatch.offerRound()
                            + ", needs_attention=" + dispatch.needsAttention()
                            : "") + ".");
                    matches.add(new Candidate(
                            DelayReason.NO_RIDER_AVAILABLE,
                            DelayConfidence.HIGH,
                            severity,
                            "Your order is ready, and we are still searching for an available rider in your area.",
                            "Check rider supply, online freshness, and dispatch radius around the restaurant."
                    ));
                }
                if (sinceReady >= cfg.resolvedAssignmentSeconds()) {
                    evidence.add("Order is READY and unassigned for " + sinceReady
                            + "s (pending_offers=" + pendingOffers + ").");
                    matches.add(new Candidate(
                            DelayReason.RIDER_ASSIGNMENT_DELAY,
                            DelayConfidence.HIGH,
                            DelaySeverity.WARNING,
                            "Your order is ready, and we are actively assigning a delivery rider.",
                            "Monitor active delivery offer batch and acceptance latency."
                    ));
                }
            } else {
                evidence.add("Order is READY and unassigned, but no READY/first_ready_at timestamp exists.");
                matches.add(new Candidate(
                        DelayReason.UNKNOWN,
                        DelayConfidence.LOW,
                        DelaySeverity.INFO,
                        "We cannot determine the exact cause of the delay from the currently available data.",
                        "Inspect missing dispatch_jobs.first_ready_at and order_status_history."
                ));
            }
        }

        // 4. Assigned rider location staleness & movement checks (evaluated independently so BOTH can surface!)
        if ((snapshot.status() == OrderStatus.READY || snapshot.status() == OrderStatus.PICKED_UP)
                && snapshot.rider().assigned()) {
            SupportOrderSnapshot.RiderEvidence rider = snapshot.rider();
            boolean offlineOrStale = Boolean.FALSE.equals(rider.online())
                    || rider.locationRecordedAt() == null
                    || !rider.locationFresh();

            if (offlineOrStale) {
                DelayConfidence confidence = (!snapshot.redisAvailable() && rider.locationRecordedAt() != null)
                        ? DelayConfidence.MEDIUM
                        : DelayConfidence.HIGH;
                evidence.add("Assigned rider location is stale or offline (online=" + rider.online()
                        + ", source=" + rider.locationSource()
                        + ", age_seconds=" + rider.locationAgeSeconds() + ").");
                matches.add(new Candidate(
                        DelayReason.LOCATION_DATA_STALE,
                        confidence,
                        DelaySeverity.WARNING,
                        "We have not received a recent location update from the assigned rider, so tracking may be delayed.",
                        "Verify rider connectivity and GPS reporting; contact rider if stale persists."
                ));
            }

            if (snapshot.status() == OrderStatus.READY
                    && snapshot.dispatch() != null
                    && snapshot.dispatch().assignedAt() != null) {
                long sinceAssigned = secondsBetween(snapshot.dispatch().assignedAt(), now);
                metrics.put("seconds_since_assigned", sinceAssigned);
                if (sinceAssigned >= cfg.resolvedPickupSeconds()) {
                    evidence.add("Rider has been assigned for " + sinceAssigned
                            + "s, but order is still READY (not PICKED_UP).");
                    matches.add(new Candidate(
                            DelayReason.RIDER_MOVEMENT_DELAY,
                            DelayConfidence.MEDIUM,
                            DelaySeverity.WARNING,
                            "Your rider has been assigned and pickup is taking longer than expected. We cannot confirm the exact cause from current tracking data.",
                            "Check pickup handoff status between rider and restaurant (no traffic or breadcrumb telemetry available)."
                    ));
                }
            } else if (snapshot.status() == OrderStatus.PICKED_UP) {
                Instant pickedUpAt = snapshot.statusTimestamp(OrderStatus.PICKED_UP);
                if (pickedUpAt != null) {
                    long sincePickedUp = secondsBetween(pickedUpAt, now);
                    metrics.put("seconds_in_current_status", sincePickedUp);

                    Double baselineSec = snapshot.baselineRestToDeliverySeconds();
                    Double distKm = rider.distanceToDestinationKm();
                    if (baselineSec == null || distKm == null) {
                        if (sincePickedUp >= cfg.resolvedTransitMinSeconds()) {
                            evidence.add("Order has been PICKED_UP for " + sincePickedUp
                                    + "s, but coordinates are incomplete so baseline transit cannot be evaluated.");
                            matches.add(new Candidate(
                                    DelayReason.UNKNOWN,
                                    DelayConfidence.LOW,
                                    DelaySeverity.INFO,
                                    "Your order is on the way, but we cannot confirm the exact cause of the delay from current tracking data.",
                                    "Missing restaurant or delivery coordinates; unable to compute straight-line baseline."
                            ));
                        }
                    } else {
                        long thresholdSec = Math.max(
                                cfg.resolvedTransitMinSeconds(),
                                Math.round(baselineSec * cfg.resolvedTransitFactor())
                        );
                        metrics.put("baseline_straight_line_seconds", Math.round(baselineSec));
                        metrics.put("transit_heuristic_threshold_seconds", thresholdSec);
                        metrics.put("distance_to_destination_km", roundTwo(distKm));

                        if (distKm > DESTINATION_ARRIVAL_KM && sincePickedUp >= thresholdSec) {
                            evidence.add("Elapsed time since PICKED_UP (" + sincePickedUp
                                    + "s) exceeds straight-line baseline heuristic (" + thresholdSec
                                    + "s) with rider " + roundTwo(distKm) + " km away. No persisted initial ETA or live traffic data exists.");
                            matches.add(new Candidate(
                                    DelayReason.RIDER_MOVEMENT_DELAY,
                                    DelayConfidence.MEDIUM,
                                    DelaySeverity.WARNING,
                                    "Your order has been on the way longer than our estimated baseline. We cannot confirm the exact cause from current tracking data.",
                                    "Monitor rider progress; cannot distinguish road detour, traffic, or stop without breadcrumbs/traffic data."
                            ));
                        }
                    }
                } else {
                    evidence.add("Order is PICKED_UP but order_status_history has no PICKED_UP timestamp.");
                    if (sinceCreated >= cfg.resolvedUnknownSeconds()) {
                        matches.add(new Candidate(
                                DelayReason.UNKNOWN,
                                DelayConfidence.LOW,
                                DelaySeverity.INFO,
                                "We cannot determine the exact cause of the delay from the currently available data.",
                                "Missing PICKED_UP history timestamp; verify order_status_history."
                        ));
                    }
                }
            }
        }

        // 5. Fallback UNKNOWN if total order age exceeds overall heuristic with no concrete match
        if (matches.isEmpty()) {
            if (sinceCreated >= cfg.resolvedUnknownSeconds()) {
                evidence.add("Order age (" + sinceCreated + "s) exceeds overall heuristic ("
                        + cfg.resolvedUnknownSeconds() + "s) without matching a specific bottleneck rule.");
                return buildResult(
                        snapshot,
                        true,
                        DelayReason.UNKNOWN,
                        List.of(),
                        DelayConfidence.LOW,
                        DelaySeverity.WARNING,
                        "Your order is taking longer than expected, but we cannot confirm the exact cause from our current data.",
                        evidence,
                        "Review full order timeline and dispatch state manually.",
                        metrics,
                        now
                );
            }
            return buildResult(
                    snapshot,
                    false,
                    DelayReason.NONE,
                    List.of(),
                    DelayConfidence.HIGH,
                    DelaySeverity.INFO,
                    "Your order appears to be progressing normally based on our current tracking data.",
                    List.of("No delay heuristics breached (status=" + snapshot.status() + ", age=" + sinceCreated + "s)."),
                    "No action required.",
                    metrics,
                    now
            );
        }

        // Explicitly rank matched signals by agreed priority order
        matches.sort(Comparator.comparingInt(c -> priorityIndex(c.reason())));
        Candidate primary = matches.get(0);
        List<DelayReason> secondary = matches.stream()
                .skip(1)
                .map(Candidate::reason)
                .filter(r -> r != primary.reason())
                .distinct()
                .toList();

        return buildResult(
                snapshot,
                true,
                primary.reason(),
                secondary,
                primary.confidence(),
                primary.severity(),
                primary.customerSummary(),
                evidence,
                primary.opsAction(),
                metrics,
                now
        );
    }

    private static int priorityIndex(DelayReason reason) {
        int idx = PRIORITY_ORDER.indexOf(reason);
        return idx >= 0 ? idx : PRIORITY_ORDER.size();
    }

    private ClassificationResult buildResult(
            SupportOrderSnapshot snapshot,
            boolean delayed,
            DelayReason primaryReason,
            List<DelayReason> secondaryReasons,
            DelayConfidence confidence,
            DelaySeverity severity,
            String customerSummary,
            List<String> evidence,
            String opsAction,
            Map<String, Object> metrics,
            Instant now
    ) {
        CustomerDelayView customerView = new CustomerDelayView(
                delayed,
                primaryReason,
                confidence,
                customerSummary,
                now
        );
        OpsDelayAssessment opsAssessment = new OpsDelayAssessment(
                snapshot.orderId(),
                snapshot.rider().riderId(),
                delayed,
                primaryReason,
                secondaryReasons,
                confidence,
                severity,
                List.copyOf(evidence),
                Map.copyOf(metrics),
                opsAction,
                now
        );
        return new ClassificationResult(customerView, opsAssessment);
    }

    private static long secondsBetween(Instant start, Instant end) {
        if (start == null || end == null) {
            return 0L;
        }
        return Math.max(0L, Duration.between(start, end).toSeconds());
    }

    private static double roundTwo(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record Candidate(
            DelayReason reason,
            DelayConfidence confidence,
            DelaySeverity severity,
            String customerSummary,
            String opsAction
    ) {
    }

    public record ClassificationResult(
            CustomerDelayView customerView,
            OpsDelayAssessment opsAssessment
    ) {
    }
}
