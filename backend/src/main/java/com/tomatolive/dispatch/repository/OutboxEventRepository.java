package com.tomatolive.dispatch.repository;

import com.tomatolive.dispatch.domain.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    @Query(value = """
            SELECT * FROM outbox_events
            WHERE status = 'PENDING'
              AND available_at <= :now
            ORDER BY available_at ASC, created_at ASC
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> claimDuePendingEvents(@Param("now") Instant now, @Param("limit") int limit);

    @Modifying
    @Query("""
            UPDATE OutboxEvent e
               SET e.status = 'PUBLISHED',
                   e.publishedAt = :now,
                   e.lastError = null
             WHERE e.id IN :ids
               AND e.status = 'PENDING'
            """)
    int markPublishedByIds(@Param("ids") Collection<UUID> ids, @Param("now") Instant now);

    @Modifying
    @Query(value = """
            INSERT INTO outbox_events (event_type, aggregate_type, aggregate_id, event_generation, payload, status, publish_attempts, available_at)
            VALUES (:eventType, :aggregateType, :aggregateId, :generation, :payload, 'PENDING', 0, :availableAt)
            ON CONFLICT (aggregate_id, event_type, event_generation) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("eventType") String eventType,
            @Param("aggregateType") String aggregateType,
            @Param("aggregateId") UUID aggregateId,
            @Param("generation") long generation,
            @Param("payload") String payload,
            @Param("availableAt") Instant availableAt
    );
}
