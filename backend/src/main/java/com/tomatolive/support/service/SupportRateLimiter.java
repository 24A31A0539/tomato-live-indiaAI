package com.tomatolive.support.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.support.config.SupportProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-customer fixed-window rate limiter backed by Redis atomic Lua INCR+EXPIRE.
 *
 * When Redis is unavailable:
 * - If failOpenOnRedisError=true (default): applies a tighter, STRICTLY BOUNDED per-instance
 *   JVM counter map with proactive bucket expiration:
 *     - Expired entries (bucket < currentBucket) are removed on bucket rollover and Redis recovery.
 *     - Total tracked keys NEVER exceed maxLocalKeys, even within a single active window.
 *     - On capacity exhaustion for a brand-new customer key inside the active window, the request
 *       fails safely with HTTP 429 SUPPORT_RATE_LIMITED instead of growing memory unboundedly.
 *   IMPORTANT: This degraded fallback is PER-INSTANCE ONLY and is NOT globally consistent
 *   across multiple backend replicas behind NGINX (effective ceiling up to N * degradedMax).
 * - If failOpenOnRedisError=false: fails closed with HTTP 503 SUPPORT_RATE_LIMITER_UNAVAILABLE.
 */
@Service
public class SupportRateLimiter {

    static final int DEFAULT_MAX_LOCAL_KEYS = 10_000;
    private static final Logger log = LoggerFactory.getLogger(SupportRateLimiter.class);
    private static final long WARN_THROTTLE_MS = 30_000L;

    private static final DefaultRedisScript<Long> INCREMENT_SCRIPT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
              redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
            end
            return count
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final SupportProperties properties;
    private final int maxLocalKeys;

    // Guarded by localLock for strict upper-bound + deterministic expiration
    private final Object localLock = new Object();
    private final LinkedHashMap<String, LocalWindowCounter> localCounters = new LinkedHashMap<>();
    private long lastPrunedBucket = Long.MIN_VALUE;
    private final AtomicLong lastDegradedWarnMs = new AtomicLong(0L);

    @Autowired
    public SupportRateLimiter(StringRedisTemplate redisTemplate, SupportProperties properties) {
        this(redisTemplate, properties, DEFAULT_MAX_LOCAL_KEYS);
    }

    SupportRateLimiter(StringRedisTemplate redisTemplate, SupportProperties properties, int maxLocalKeys) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.maxLocalKeys = Math.max(1, maxLocalKeys);
    }

    public void checkAllowed(UUID customerId, Instant now) {
        SupportProperties.RateLimitProperties cfg = properties.resolvedRateLimit();
        int windowSeconds = cfg.resolvedWindowSeconds();
        long bucket = now.getEpochSecond() / windowSeconds;
        String key = "rate:support:" + customerId + ":" + bucket;

        try {
            Long count = redisTemplate.execute(
                    INCREMENT_SCRIPT,
                    List.of(key),
                    String.valueOf(windowSeconds + 5)
            );
            // Proactively purge stale fallback entries once Redis is healthy again
            pruneExpiredLocal(bucket, true);
            if (count != null && count > cfg.resolvedMaxRequests()) {
                throw new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "SUPPORT_RATE_LIMITED",
                        "Too many support requests. Please wait a moment and try again."
                );
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            handleRedisUnavailable(customerId, bucket, cfg, ex);
        }
    }

    int localCounterSize() {
        synchronized (localLock) {
            return localCounters.size();
        }
    }

    private void handleRedisUnavailable(
            UUID customerId,
            long bucket,
            SupportProperties.RateLimitProperties cfg,
            RuntimeException cause
    ) {
        long nowMs = System.currentTimeMillis();
        long prev = lastDegradedWarnMs.get();
        if (nowMs - prev >= WARN_THROTTLE_MS && lastDegradedWarnMs.compareAndSet(prev, nowMs)) {
            log.warn("event=SUPPORT_RATE_LIMITER_DEGRADED fail_open={} degraded_max_per_instance={} max_local_keys={} reason={}",
                    cfg.failOpenOnRedisError(),
                    cfg.resolvedDegradedMaxPerInstance(),
                    maxLocalKeys,
                    cause.getClass().getSimpleName());
        }

        if (!cfg.failOpenOnRedisError()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SUPPORT_RATE_LIMITER_UNAVAILABLE",
                    "Support service is temporarily unavailable. Please try again shortly."
            );
        }

        String localKey = customerId + ":" + bucket;
        int count;
        synchronized (localLock) {
            pruneExpiredLocked(bucket, false);
            LocalWindowCounter existing = localCounters.get(localKey);
            if (existing == null) {
                if (localCounters.size() >= maxLocalKeys) {
                    // Fail safely at capacity — never grow memory unboundedly and never evict active throttled keys
                    throw new ApiException(
                            HttpStatus.TOO_MANY_REQUESTS,
                            "SUPPORT_RATE_LIMITED",
                            "Support service is busy right now. Please wait a moment and try again."
                    );
                }
                existing = new LocalWindowCounter(bucket, 0);
                localCounters.put(localKey, existing);
            }
            existing.count += 1;
            count = existing.count;
        }

        if (count > cfg.resolvedDegradedMaxPerInstance()) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "SUPPORT_RATE_LIMITED",
                    "Too many support requests. Please wait a moment and try again."
            );
        }
    }

    private void pruneExpiredLocal(long currentBucket, boolean forceWhenNonEmpty) {
        synchronized (localLock) {
            if (localCounters.isEmpty()) {
                return;
            }
            pruneExpiredLocked(currentBucket, forceWhenNonEmpty);
        }
    }

    private void pruneExpiredLocked(long currentBucket, boolean forceWhenNonEmpty) {
        if (!forceWhenNonEmpty && currentBucket <= lastPrunedBucket) {
            return;
        }
        Iterator<Map.Entry<String, LocalWindowCounter>> it = localCounters.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().bucket < currentBucket) {
                it.remove();
            }
        }
        lastPrunedBucket = currentBucket;
    }

    private static final class LocalWindowCounter {
        final long bucket;
        int count;

        LocalWindowCounter(long bucket, int count) {
            this.bucket = bucket;
            this.count = count;
        }
    }
}
