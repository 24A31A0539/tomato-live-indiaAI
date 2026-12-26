package com.tomatolive.dispatch.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.dispatch.service.DispatchTransactionalService.BatchOutcome;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderRepository.OrderDispatchTarget;
import com.tomatolive.rider.service.RiderGeoStore;
import com.tomatolive.rider.service.RiderGeoStore.NearbyRiderCandidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Coordinates the 3-phase asynchronous dispatch flow:
 *   Phase A (NO DB lock): Read restaurant coordinates + query Redis GEO for fresh nearby riders.
 *   Phase B (Short PG tx): Lock order -> sorted riders -> offers, verify eligibility, emit parallel batch.
 *   Phase C (Caller): XACK Redis Stream entry strictly after Phase B commits.
 */
@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final OrderRepository orderRepository;
    private final RiderGeoStore riderGeoStore;
    private final DispatchTransactionalService transactionalService;
    private final DispatchProperties dispatchProperties;

    public DispatchService(
            OrderRepository orderRepository,
            RiderGeoStore riderGeoStore,
            DispatchTransactionalService transactionalService,
            DispatchProperties dispatchProperties
    ) {
        this.orderRepository = orderRepository;
        this.riderGeoStore = riderGeoStore;
        this.transactionalService = transactionalService;
        this.dispatchProperties = dispatchProperties;
    }

    public BatchOutcome processOrderReady(UUID orderId, long eventGeneration) {
        // Phase A: Lightweight projection fetch (no DB lock, no items/customer/rider graph)
        OrderDispatchTarget target = orderRepository.findDispatchTargetById(orderId).orElse(null);
        if (target == null) {
            return BatchOutcome.SKIP_MISSING;
        }
        if (target.getStatus() != OrderStatus.READY || target.getRiderId() != null) {
            return BatchOutcome.SKIP_NOT_ELIGIBLE;
        }

        BigDecimal lat = target.getRestaurantLatitude();
        BigDecimal lng = target.getRestaurantLongitude();

        // Query Redis GEO for fresh nearby candidates (never hold PG locks during Redis I/O)
        List<NearbyRiderCandidate> candidates = riderGeoStore.findNearbyFreshCandidates(
                lat.doubleValue(),
                lng.doubleValue(),
                dispatchProperties.radiusKm(),
                dispatchProperties.resolvedGeoCandidateLimit(),
                System.currentTimeMillis()
        );

        // Phase B: Short PG-only transaction with strict locking & generation fencing
        BatchOutcome outcome = transactionalService.createOfferBatchForGeneration(
                orderId, eventGeneration, candidates
        );
        log.debug("Dispatched order {} (gen={}): candidates={}, outcome={}",
                orderId, eventGeneration, candidates.size(), outcome);
        return outcome;
    }
}
