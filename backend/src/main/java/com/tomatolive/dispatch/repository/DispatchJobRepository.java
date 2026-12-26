package com.tomatolive.dispatch.repository;

import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.DispatchJobState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DispatchJobRepository extends JpaRepository<DispatchJob, UUID> {

    Optional<DispatchJob> findByOrderId(UUID orderId);

    @Query("""
            SELECT j FROM DispatchJob j
            JOIN FETCH j.order o
            WHERE j.state = :state
              AND o.status = 'READY'
              AND o.rider IS NULL
              AND j.nextRetryAt <= :now
              AND NOT EXISTS (
                  SELECT e.id FROM OutboxEvent e
                  WHERE e.aggregateId = o.id
                    AND e.eventType = 'ORDER_READY'
                    AND e.eventGeneration = j.generation
              )
            ORDER BY j.nextRetryAt ASC
            """)
    List<DispatchJob> findDueJobsMissingOutbox(
            @Param("state") DispatchJobState state,
            @Param("now") Instant now
    );
}
