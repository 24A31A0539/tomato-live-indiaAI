package com.tomatolive.dispatch.service;

import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.DispatchJobState;
import com.tomatolive.dispatch.domain.OutboxEvent;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.dispatch.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Safety net that re-inserts missing outbox_events for any due SEARCHING dispatch_jobs
 * so a READY order can never stay stranded without a dispatch trigger.
 */
@Component
@ConditionalOnProperty(name = "app.dispatch.worker-enabled", havingValue = "true", matchIfMissing = true)
public class UnassignedOrderReconciler {

    private static final Logger log = LoggerFactory.getLogger(UnassignedOrderReconciler.class);

    private final DispatchJobRepository dispatchJobRepository;
    private final OutboxEventRepository outboxEventRepository;

    public UnassignedOrderReconciler(
            DispatchJobRepository dispatchJobRepository,
            OutboxEventRepository outboxEventRepository
    ) {
        this.dispatchJobRepository = dispatchJobRepository;
        this.outboxEventRepository = outboxEventRepository;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.reconcile-ms:15000}", initialDelay = 15000)
    @Transactional
    public void reconcileMissingOutboxEvents() {
        Instant now = Instant.now();
        List<DispatchJob> stranded = dispatchJobRepository.findDueJobsMissingOutbox(DispatchJobState.SEARCHING, now);
        if (stranded.isEmpty()) {
            return;
        }

        int inserted = 0;
        for (DispatchJob job : stranded) {
            OutboxEvent event = OutboxEvent.orderReady(job.getOrder().getId(), job.getGeneration(), now);
            inserted += outboxEventRepository.insertIfAbsent(
                    event.getEventType(),
                    event.getAggregateType(),
                    event.getAggregateId(),
                    event.getEventGeneration(),
                    event.getPayload(),
                    event.getAvailableAt()
            );
        }
        if (inserted > 0) {
            log.warn("Reconciler re-inserted {} missing ORDER_READY outbox event(s)", inserted);
        }
    }
}
