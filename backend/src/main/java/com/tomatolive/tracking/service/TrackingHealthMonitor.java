package com.tomatolive.tracking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tracks Redis Pub/Sub availability and fires recovery callbacks on false -> true transitions
 * so open SSE streams resynchronize cleanly from PostgreSQL before resuming normal live delivery.
 */
@Component
public class TrackingHealthMonitor {

    private static final Logger log = LoggerFactory.getLogger(TrackingHealthMonitor.class);

    private final StringRedisTemplate redisTemplate;
    private final AtomicBoolean redisAvailable = new AtomicBoolean(true);
    private final List<Runnable> recoveryCallbacks = new CopyOnWriteArrayList<>();

    public TrackingHealthMonitor(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public boolean isRedisAvailable() {
        return redisAvailable.get();
    }

    public void onRecovery(Runnable callback) {
        recoveryCallbacks.add(callback);
    }

    public void markUnavailable(String reason) {
        if (redisAvailable.compareAndSet(true, false)) {
            log.warn("Tracking Redis entered DEGRADED mode: {}", reason);
        }
    }

    public void markAvailable() {
        if (redisAvailable.compareAndSet(false, true)) {
            log.info("Tracking Redis recovered; triggering SSE resynchronization callbacks");
            for (Runnable cb : recoveryCallbacks) {
                try {
                    cb.run();
                } catch (Exception ex) {
                    log.warn("Error executing tracking Redis recovery callback: {}", ex.getMessage());
                }
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.tracking.redis-probe-ms:5000}", initialDelay = 5000)
    public void probeRedis() {
        if (redisAvailable.get()) {
            return;
        }
        try {
            String pong = redisTemplate.execute((RedisConnection conn) -> conn.ping());
            if ("PONG".equalsIgnoreCase(pong)) {
                markAvailable();
            }
        } catch (Exception ex) {
            log.debug("Tracking Redis still unavailable during probe: {}", ex.getMessage());
        }
    }
}
