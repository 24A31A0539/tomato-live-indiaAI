package com.tomatolive.rider.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.repository.RiderProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Rebuilds/repairs Redis GEO from authoritative fresh PostgreSQL rider locations on startup
 * and periodically afterwards. Uses the same atomic Lua script and remaining TTL as live ingestion
 * so stale data never overwrites newer updates.
 */
@Component
@ConditionalOnProperty(name = "app.dispatch.worker-enabled", havingValue = "true", matchIfMissing = true)
public class RedisGeoRebuildService {

    private static final Logger log = LoggerFactory.getLogger(RedisGeoRebuildService.class);

    private final RiderProfileRepository riderProfileRepository;
    private final RiderGeoStore riderGeoStore;
    private final DispatchProperties dispatchProperties;
    private final TransactionTemplate transactionTemplate;

    public RedisGeoRebuildService(
            RiderProfileRepository riderProfileRepository,
            RiderGeoStore riderGeoStore,
            DispatchProperties dispatchProperties,
            TransactionTemplate transactionTemplate
    ) {
        this.riderProfileRepository = riderProfileRepository;
        this.riderGeoStore = riderGeoStore;
        this.dispatchProperties = dispatchProperties;
        this.transactionTemplate = transactionTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        try {
            rebuildFromPostgres();
        } catch (Exception ex) {
            log.warn("Initial Redis GEO rebuild failed (will retry on schedule): {}", ex.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${app.dispatch.geo-rebuild-ms:20000}", initialDelay = 20000)
    public void scheduledRebuild() {
        try {
            rebuildFromPostgres();
        } catch (Exception ex) {
            log.warn("Scheduled Redis GEO rebuild failed: {}", ex.getMessage());
        }
    }

    public int rebuildFromPostgres() {
        Instant now = Instant.now();
        long offlineMillis = dispatchProperties.resolvedRiderOfflineMillis();
        Instant cutoff = now.minusMillis(offlineMillis);

        List<FreshRiderSnapshot> freshRiders = transactionTemplate.execute(status -> {
            List<RiderProfile> rows = riderProfileRepository.findFreshOnlineRiders(cutoff);
            return rows.stream()
                    .map(r -> new FreshRiderSnapshot(
                            r.getId(),
                            r.getLastLatitude(),
                            r.getLastLongitude(),
                            r.getLastLocationAt()
                    ))
                    .toList();
        });

        Set<String> validFreshIds = new HashSet<>();
        int synced = 0;
        if (freshRiders != null) {
            for (FreshRiderSnapshot r : freshRiders) {
                long ageMs = Math.max(0L, Duration.between(r.lastLocationAt(), now).toMillis());
                long remainingTtlMs = offlineMillis - ageMs;
                if (remainingTtlMs <= 0) {
                    continue;
                }
                long res = riderGeoStore.upsertLocationAtomic(
                        r.id(),
                        r.latitude(),
                        r.longitude(),
                        r.lastLocationAt().toEpochMilli(),
                        remainingTtlMs
                );
                if (res >= 0) {
                    validFreshIds.add(r.id().toString());
                    if (res == 1) {
                        synced += 1;
                    }
                }
            }
        }

        int pruned = riderGeoStore.pruneStaleGeoMembers(validFreshIds, now.toEpochMilli());
        if (synced > 0 || pruned > 0) {
            log.debug("Redis GEO rebuild complete: synced={}, pruned={}", synced, pruned);
        }
        return synced;
    }

    private record FreshRiderSnapshot(
            java.util.UUID id,
            java.math.BigDecimal latitude,
            java.math.BigDecimal longitude,
            Instant lastLocationAt
    ) {
    }
}
