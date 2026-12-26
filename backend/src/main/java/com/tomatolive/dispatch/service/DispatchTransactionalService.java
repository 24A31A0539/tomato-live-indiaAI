package com.tomatolive.dispatch.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.dispatch.domain.DeliveryOffer;
import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.DispatchJobState;
import com.tomatolive.dispatch.domain.OutboxEvent;
import com.tomatolive.dispatch.repository.DeliveryOfferRepository;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.dispatch.repository.OutboxEventRepository;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.rider.api.dto.OfferActionResponse;
import com.tomatolive.rider.api.dto.RiderOffersResponse;
import com.tomatolive.rider.service.RiderGeoStore.NearbyRiderCandidate;
import com.tomatolive.tracking.event.OrderRiderAssignedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Short, PostgreSQL-only transactions for dispatch, offer acceptance, rejection, and expiry.
 *
 * ZERO Redis or external network calls happen inside any method holding database locks.
 * Strict global lock order across all write paths prevents deadlocks:
 *   1. orders (PESSIMISTIC_WRITE)
 *   2. rider_profiles (PESSIMISTIC_WRITE, sorted ascending by UUID)
 *   3. delivery_offers (PESSIMISTIC_WRITE)
 */
@Service
public class DispatchTransactionalService {

    private static final Logger log = LoggerFactory.getLogger(DispatchTransactionalService.class);

    private final OrderRepository orderRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final UserRoleRepository userRoleRepository;
    private final DispatchJobRepository dispatchJobRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final DeliveryOfferRepository deliveryOfferRepository;
    private final DispatchProperties dispatchProperties;
    private final TransactionTemplate transactionTemplate;
    private ApplicationEventPublisher eventPublisher;

    public DispatchTransactionalService(
            OrderRepository orderRepository,
            RiderProfileRepository riderProfileRepository,
            UserRoleRepository userRoleRepository,
            DispatchJobRepository dispatchJobRepository,
            OutboxEventRepository outboxEventRepository,
            DeliveryOfferRepository deliveryOfferRepository,
            DispatchProperties dispatchProperties,
            TransactionTemplate transactionTemplate
    ) {
        this.orderRepository = orderRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.userRoleRepository = userRoleRepository;
        this.dispatchJobRepository = dispatchJobRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.deliveryOfferRepository = deliveryOfferRepository;
        this.dispatchProperties = dispatchProperties;
        this.transactionTemplate = transactionTemplate;
    }

    @Autowired(required = false)
    public void setEventPublisher(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /**
     * Exact official response format for GET /api/riders/{id}/offers.
     */
    @Transactional(readOnly = true)
    public RiderOffersResponse getActiveOffersForRider(AuthenticatedUser caller, UUID riderId) {
        enforceRiderOwnershipOrAdmin(caller, riderId);
        List<DeliveryOffer> offers = deliveryOfferRepository.findActivePendingForRider(riderId, Instant.now());
        List<RiderOffersResponse.OfferEntry> entries = offers.stream()
                .map(o -> new RiderOffersResponse.OfferEntry(o.getId(), o.getOrder().getId()))
                .toList();
        return new RiderOffersResponse(entries);
    }

    /**
     * Creates a parallel batch (1..offerBatchSize) of PENDING delivery offers under strict fencing.
     */
    @Transactional
    public BatchOutcome createOfferBatchForGeneration(
            UUID orderId,
            long eventGeneration,
            List<NearbyRiderCandidate> candidates
    ) {
        Instant now = Instant.now();
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null) {
            return BatchOutcome.SKIP_MISSING;
        }
        if (order.getStatus() != OrderStatus.READY || order.getRider() != null) {
            return BatchOutcome.SKIP_NOT_ELIGIBLE;
        }

        DispatchJob job = dispatchJobRepository.findByOrderId(orderId).orElse(null);
        if (job == null
                || job.getState() == DispatchJobState.ASSIGNED
                || job.getState() == DispatchJobState.PAUSED) {
            return BatchOutcome.SKIP_NOT_ELIGIBLE;
        }

        // Fencing: discard stale stream deliveries from an earlier generation
        if (eventGeneration < job.getGeneration()) {
            return BatchOutcome.SKIP_STALE_GENERATION;
        }

        // Duplicate delivery safety: never top up or create another batch while offers are still pending
        long pendingCount = deliveryOfferRepository.countByOrderIdAndStatus(orderId, DeliveryOfferStatus.PENDING);
        if (job.getState() == DispatchJobState.OFFERED && pendingCount > 0) {
            return BatchOutcome.SKIP_ALREADY_OFFERED;
        }

        // Permanent exclusion: a rider never receives a second offer for the same order
        Set<UUID> alreadyOffered = new HashSet<>(deliveryOfferRepository.findOfferedRiderIds(orderId));
        Map<UUID, Integer> distanceByRider = new LinkedHashMap<>();
        for (NearbyRiderCandidate candidate : candidates) {
            if (!alreadyOffered.contains(candidate.riderId())) {
                distanceByRider.putIfAbsent(candidate.riderId(), candidate.distanceMeters());
            }
        }

        List<RiderProfile> eligible = new ArrayList<>();
        if (!distanceByRider.isEmpty()) {
            Instant freshnessCutoff = now.minusMillis(dispatchProperties.resolvedRiderOfflineMillis());
            // Step 2a: Single unlocked SQL query removes full/offline/ineligible riders (no N+1, no wide locks)
            Set<UUID> eligibleIds = new HashSet<>(
                    riderProfileRepository.findEligibleRiderIds(distanceByRider.keySet(), freshnessCutoff)
            );

            if (!eligibleIds.isEmpty()) {
                int batchSize = dispatchProperties.resolvedOfferBatchSize();
                int shortlistLimit = Math.max(batchSize * 3, 6);
                List<UUID> shortlist = eligibleIds.stream()
                        .sorted(Comparator
                                .comparingInt((UUID id) -> distanceByRider.getOrDefault(id, Integer.MAX_VALUE))
                                .thenComparing(Comparator.naturalOrder()))
                        .limit(shortlistLimit)
                        .sorted(Comparator.naturalOrder()) // lock ascending by UUID (deadlock-free)
                        .toList();

                // Step 2b: Lock ONLY the small shortlist and re-verify all predicates atomically in PostgreSQL
                eligible.addAll(riderProfileRepository.findEligibleByIdsForUpdateSorted(shortlist, freshnessCutoff));
            }
        }

        // Prefer nearest eligible riders; break ties deterministically by riderId
        eligible.sort(Comparator
                .comparingInt((RiderProfile r) -> distanceByRider.getOrDefault(r.getId(), Integer.MAX_VALUE))
                .thenComparing(RiderProfile::getId));

        int batchSize = dispatchProperties.resolvedOfferBatchSize();
        List<RiderProfile> selected = eligible.size() > batchSize
                ? eligible.subList(0, batchSize)
                : eligible;

        if (selected.isEmpty()) {
            scheduleNoRiderRetry(order, job, now);
            return BatchOutcome.NO_RIDERS_RETRY_SCHEDULED;
        }

        int attemptNumber = job.getOfferRound() + 1;
        Instant expiresAt = now.plusSeconds(Math.max(1L, dispatchProperties.offerExpirySeconds()));

        for (RiderProfile rider : selected) {
            rider.reserveCapacity();
            DeliveryOffer offer = new DeliveryOffer(
                    order,
                    rider,
                    attemptNumber,
                    distanceByRider.get(rider.getId()),
                    expiresAt
            );
            deliveryOfferRepository.save(offer);
        }

        riderProfileRepository.saveAll(selected);
        job.markOffered(now);
        order.markDispatchOffered();
        dispatchJobRepository.saveAndFlush(job);
        orderRepository.saveAndFlush(order);
        deliveryOfferRepository.flush();

        log.debug("Created {} offer(s) for order {} (round={}, gen={})",
                selected.size(), orderId, attemptNumber, job.getGeneration());
        return BatchOutcome.OFFERS_CREATED;
    }

    /**
     * Atomically accepts a PENDING offer, cancels competing PENDING offers, releases their
     * reserved capacity, promotes winner's capacity reserved->active, and assigns the order.
     */
    public OfferActionResponse acceptOffer(AuthenticatedUser caller, UUID riderIdPath, UUID offerId) {
        enforceRiderOwnershipOrAdmin(caller, riderIdPath);

        DeliveryOfferRepository.ExpiredOfferProjection ids = deliveryOfferRepository.findIdsByOfferId(offerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OFFER_NOT_FOUND", "Offer not found."));

        if (!ids.getRiderId().equals(riderIdPath)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to respond to this offer.");
        }

        AcceptOutcome outcome = transactionTemplate.execute(status ->
                acceptOfferInTx(ids.getOrderId(), riderIdPath, offerId));

        if (outcome == null) {
            throw new IllegalStateException("Accept offer transaction returned no result.");
        }
        if (outcome.expired()) {
            // Release reserved capacity cleanly in its own transaction before returning 409
            expireOffer(offerId);
            throw new ApiException(HttpStatus.CONFLICT, "OFFER_EXPIRED",
                    "This delivery offer has expired and can no longer be accepted.");
        }
        return outcome.response();
    }

    private AcceptOutcome acceptOfferInTx(UUID orderId, UUID riderIdPath, UUID offerId) {
        Instant now = Instant.now();

        // Lock order step 1: orders
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));

        // Read rider IDs holding pending offers (safe because orders lock serializes offer writes)
        Set<UUID> riderIdsToLock = new TreeSet<>(deliveryOfferRepository.findPendingRiderIdsByOrderId(orderId));
        riderIdsToLock.add(riderIdPath);

        // Lock order step 2: rider_profiles sorted ascending by UUID
        List<RiderProfile> lockedRiders = riderProfileRepository.findByIdsForUpdateSorted(riderIdsToLock);
        Map<UUID, RiderProfile> riderById = new HashMap<>();
        for (RiderProfile r : lockedRiders) {
            riderById.put(r.getId(), r);
        }

        // Lock order step 3: delivery_offers
        List<DeliveryOffer> pendingOffers = deliveryOfferRepository.findPendingByOrderIdForUpdate(orderId);
        DeliveryOffer targetOffer = pendingOffers.stream()
                .filter(o -> o.getId().equals(offerId))
                .findFirst()
                .orElse(null);

        if (targetOffer == null) {
            DeliveryOffer current = deliveryOfferRepository.findById(offerId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OFFER_NOT_FOUND", "Offer not found."));
            if (current.getStatus() == DeliveryOfferStatus.EXPIRED) {
                throw new ApiException(HttpStatus.CONFLICT, "OFFER_EXPIRED",
                        "This delivery offer has expired and can no longer be accepted.");
            }
            if (current.getStatus() == DeliveryOfferStatus.CANCELLED && order.getRider() != null) {
                throw new ApiException(HttpStatus.CONFLICT, "ORDER_ALREADY_ASSIGNED",
                        "This order has already been assigned to another rider.");
            }
            throw new ApiException(HttpStatus.CONFLICT, "OFFER_NOT_PENDING",
                    "Offer cannot be accepted from status " + current.getStatus() + ".");
        }

        if (targetOffer.isExpiredAt(now)) {
            return new AcceptOutcome(true, null);
        }

        if (order.getStatus() != OrderStatus.READY || order.getRider() != null) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_ALREADY_ASSIGNED",
                    "Order is no longer available for rider assignment.");
        }

        RiderProfile winner = riderById.get(riderIdPath);
        if (winner == null
                || winner.getUser().getStatus() == UserStatus.SUSPENDED
                || !userRoleRepository.existsByUserIdAndRoleAndActiveTrue(winner.getUser().getId(), RoleName.RIDER)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Rider account is not eligible to accept offers.");
        }

        // Winning rider transitions reserved -> active
        targetOffer.accept(now);
        winner.promoteReservedToActive();

        // Competing pending offers are cancelled and their reserved capacity released exactly once
        for (DeliveryOffer other : pendingOffers) {
            if (!other.getId().equals(offerId)) {
                other.cancel(now);
                RiderProfile loser = riderById.get(other.getRider().getId());
                if (loser != null) {
                    loser.releaseReservedCapacity();
                }
            }
        }

        order.assignRider(winner);
        DispatchJob job = dispatchJobRepository.findByOrderId(orderId)
                .orElseThrow(() -> new IllegalStateException("Missing dispatch_job for READY order " + orderId));
        job.markAssigned(now);

        deliveryOfferRepository.saveAll(pendingOffers);
        riderProfileRepository.saveAll(riderById.values());
        orderRepository.saveAndFlush(order);
        dispatchJobRepository.saveAndFlush(job);
        deliveryOfferRepository.flush();

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new OrderRiderAssignedEvent(orderId, winner.getId(), now));
        }

        log.info("Order {} assigned to rider {} via offer {}", orderId, winner.getId(), offerId);
        return new AcceptOutcome(false, new OfferActionResponse(
                targetOffer.getId(),
                orderId,
                winner.getId(),
                targetOffer.getStatus(),
                targetOffer.getRespondedAt()
        ));
    }

    /**
     * Rejects a PENDING offer, releases reserved capacity once, and schedules next dispatch round
     * if this was the last pending offer for the order.
     */
    @Transactional
    public OfferActionResponse rejectOffer(AuthenticatedUser caller, UUID riderIdPath, UUID offerId) {
        enforceRiderOwnershipOrAdmin(caller, riderIdPath);

        DeliveryOfferRepository.ExpiredOfferProjection ids = deliveryOfferRepository.findIdsByOfferId(offerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OFFER_NOT_FOUND", "Offer not found."));

        if (!ids.getRiderId().equals(riderIdPath)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to respond to this offer.");
        }

        OfferActionResponse response = resolveOfferDeclined(
                ids.getOrderId(), riderIdPath, offerId, DeliveryOfferStatus.REJECTED, Instant.now());

        if (response == null) {
            DeliveryOffer current = deliveryOfferRepository.findById(offerId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OFFER_NOT_FOUND", "Offer not found."));
            throw new ApiException(HttpStatus.CONFLICT, "OFFER_NOT_PENDING",
                    "Offer cannot be rejected from status " + current.getStatus() + ".");
        }
        return response;
    }

    /**
     * Idempotently expires a PENDING offer, releasing reserved capacity once and scheduling
     * the next dispatch round if this was the last pending offer for the order.
     */
    @Transactional
    public boolean expireOffer(UUID offerId) {
        DeliveryOfferRepository.ExpiredOfferProjection ids = deliveryOfferRepository.findIdsByOfferId(offerId)
                .orElse(null);
        if (ids == null) {
            return false;
        }
        OfferActionResponse response = resolveOfferDeclined(
                ids.getOrderId(), ids.getRiderId(), offerId, DeliveryOfferStatus.EXPIRED, Instant.now());
        return response != null;
    }

    private OfferActionResponse resolveOfferDeclined(
            UUID orderId,
            UUID riderId,
            UUID offerId,
            DeliveryOfferStatus terminalStatus,
            Instant now
    ) {
        // Lock order step 1: orders
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null) {
            return null;
        }

        // Lock order step 2: rider_profiles sorted ascending
        RiderProfile rider = riderProfileRepository.findByIdForUpdate(riderId).orElse(null);
        if (rider == null) {
            return null;
        }

        // Lock order step 3: delivery_offers
        List<DeliveryOffer> pendingOffers = deliveryOfferRepository.findPendingByOrderIdForUpdate(orderId);
        DeliveryOffer targetOffer = pendingOffers.stream()
                .filter(o -> o.getId().equals(offerId))
                .findFirst()
                .orElse(null);

        if (targetOffer == null) {
            // Already accepted/rejected/expired/cancelled — exact-once capacity guard
            return null;
        }

        if (terminalStatus == DeliveryOfferStatus.REJECTED) {
            targetOffer.reject(now);
        } else {
            targetOffer.expire(now);
        }
        rider.releaseReservedCapacity();

        deliveryOfferRepository.saveAndFlush(targetOffer);
        riderProfileRepository.saveAndFlush(rider);

        int remainingPending = pendingOffers.size() - 1;
        if (remainingPending == 0 && order.getRider() == null && order.getStatus() == OrderStatus.READY) {
            DispatchJob job = dispatchJobRepository.findByOrderId(orderId).orElse(null);
            if (job != null && job.getState() != DispatchJobState.ASSIGNED) {
                job.scheduleRetry(
                        now,
                        "ALL_OFFERS_DECLINED_OR_EXPIRED",
                        dispatchProperties.attentionRetryThreshold(),
                        now
                );
                order.markDispatchSearching();
                dispatchJobRepository.saveAndFlush(job);
                orderRepository.saveAndFlush(order);
                insertOutboxEvent(orderId, job.getGeneration(), now);
                log.debug("All offers resolved for order {}; scheduled gen={} retry", orderId, job.getGeneration());
            }
        }

        return new OfferActionResponse(
                targetOffer.getId(),
                orderId,
                riderId,
                targetOffer.getStatus(),
                targetOffer.getRespondedAt()
        );
    }

    private void scheduleNoRiderRetry(Order order, DispatchJob job, Instant now) {
        int nextRetryCount = job.getRetryCount() + 1;
        long backoffSeconds = computeRetryBackoffSeconds(nextRetryCount);
        long jitterMaxMs = dispatchProperties.resolvedRetryJitterMaxMs();
        long jitterMs = jitterMaxMs > 0 ? ThreadLocalRandom.current().nextLong(0L, jitterMaxMs + 1L) : 0L;
        Instant nextRetryAt = now.plusSeconds(backoffSeconds).plusMillis(jitterMs);

        job.scheduleRetry(
                nextRetryAt,
                "NO_ELIGIBLE_RIDERS_AVAILABLE",
                dispatchProperties.attentionRetryThreshold(),
                now
        );
        order.markDispatchSearching();
        dispatchJobRepository.saveAndFlush(job);
        orderRepository.saveAndFlush(order);
        insertOutboxEvent(order.getId(), job.getGeneration(), nextRetryAt);

        if (job.isNeedsAttention()) {
            log.warn("Order {} needs attention: no eligible riders after {} retries (next retry at {})",
                    order.getId(), job.getRetryCount(), nextRetryAt);
        } else {
            log.debug("No eligible riders for order {}; scheduled retry #{} (gen={}) at {}",
                    order.getId(), job.getRetryCount(), job.getGeneration(), nextRetryAt);
        }
    }

    private void insertOutboxEvent(UUID orderId, long generation, Instant availableAt) {
        OutboxEvent event = OutboxEvent.orderReady(orderId, generation, availableAt);
        outboxEventRepository.insertIfAbsent(
                event.getEventType(),
                event.getAggregateType(),
                event.getAggregateId(),
                event.getEventGeneration(),
                event.getPayload(),
                event.getAvailableAt()
        );
    }

    /**
     * Capped retry backoff so legitimate paid orders remain retryable forever without flooding:
     *   attempts 1..5  ->  2s
     *   attempts 6..10 ->  5s
     *   attempt  11    -> 10s
     *   attempt  12+   -> 15s cap
     */
    public static long computeRetryBackoffSeconds(int retryAttempt) {
        if (retryAttempt <= 5) {
            return 2L;
        }
        if (retryAttempt <= 10) {
            return 5L;
        }
        if (retryAttempt == 11) {
            return 10L;
        }
        return 15L;
    }

    private void enforceRiderOwnershipOrAdmin(AuthenticatedUser caller, UUID riderId) {
        if (caller.hasRole(RoleName.ADMIN)) {
            return;
        }
        if (caller.hasRole(RoleName.RIDER) && caller.riderId() != null && caller.riderId().equals(riderId)) {
            return;
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                "You do not have permission to access this rider's offers.");
    }

    public enum BatchOutcome {
        OFFERS_CREATED,
        NO_RIDERS_RETRY_SCHEDULED,
        SKIP_MISSING,
        SKIP_NOT_ELIGIBLE,
        SKIP_STALE_GENERATION,
        SKIP_ALREADY_OFFERED
    }

    private record AcceptOutcome(boolean expired, OfferActionResponse response) {
    }
}
