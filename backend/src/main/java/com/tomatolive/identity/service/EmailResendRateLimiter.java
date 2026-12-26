package com.tomatolive.identity.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.config.EmailProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dual fixed-window rate limiter for POST /api/auth/verify-email/resend:
 * - Per client IP (default 10 / 15 min) -> throws 429 EMAIL_RESEND_RATE_LIMITED.
 * - Per normalized email SHA-256 hash (default 3 / 15 min) -> returns false so caller
 *   silently returns the same generic 202 response (prevents account enumeration).
 *
 * Uses a strictly bounded, expiring per-JVM fallback map when Redis is unavailable.
 */
@Service
public class EmailResendRateLimiter {

    static final int DEFAULT_MAX_LOCAL_KEYS = 10_000;
    private static final Logger log = LoggerFactory.getLogger(EmailResendRateLimiter.class);
    private static final long WARN_THROTTLE_MS = 30_000L;

    private static final DefaultRedisScript<Long> INCREMENT_SCRIPT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
              redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
            end
            return count
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final EmailProperties properties;
    private final int maxLocalKeys;

    private final Object localLock = new Object();
    private final LinkedHashMap<String, LocalCounter> localCounters = new LinkedHashMap<>();
    private long lastPrunedBucket = Long.MIN_VALUE;
    private final AtomicLong lastWarnMs = new AtomicLong(0L);

    @Autowired
    public EmailResendRateLimiter(StringRedisTemplate redisTemplate, EmailProperties properties) {
        this(redisTemplate, properties, DEFAULT_MAX_LOCAL_KEYS);
    }

    EmailResendRateLimiter(StringRedisTemplate redisTemplate, EmailProperties properties, int maxLocalKeys) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.maxLocalKeys = Math.max(1, maxLocalKeys);
    }

    public void checkIpAllowed(String clientIp, Instant now) {
        EmailProperties.ResendRateLimitProperties cfg = properties.resolvedResendRateLimit();
        int windowSeconds = cfg.resolvedWindowSeconds();
        long bucket = now.getEpochSecond() / windowSeconds;
        String ipKey = "rate:email-resend:ip:" + sha256Hex(normalizeKey(clientIp)) + ":" + bucket;

        if (!incrementAndCheck(ipKey, bucket, windowSeconds, cfg.resolvedMaxPerIp())) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "EMAIL_RESEND_RATE_LIMITED",
                    "Too many verification email requests. Please wait before trying again."
            );
        }
    }

    /**
     * Returns true if the normalized email is still within its resend quota; false if silently throttled.
     */
    public boolean checkEmailAllowedSilently(String normalizedEmail, Instant now) {
        EmailProperties.ResendRateLimitProperties cfg = properties.resolvedResendRateLimit();
        int windowSeconds = cfg.resolvedWindowSeconds();
        long bucket = now.getEpochSecond() / windowSeconds;
        String emailKey = "rate:email-resend:email:" + sha256Hex(normalizeKey(normalizedEmail)) + ":" + bucket;
        return incrementAndCheck(emailKey, bucket, windowSeconds, cfg.resolvedMaxPerEmail());
    }

    private boolean incrementAndCheck(String key, long bucket, int windowSeconds, int limit) {
        try {
            Long count = redisTemplate.execute(
                    INCREMENT_SCRIPT,
                    List.of(key),
                    String.valueOf(windowSeconds + 10)
            );
            pruneExpiredLocal(bucket, true);
            return count == null || count <= limit;
        } catch (RuntimeException ex) {
            long nowMs = System.currentTimeMillis();
            long prev = lastWarnMs.get();
            if (nowMs - prev >= WARN_THROTTLE_MS && lastWarnMs.compareAndSet(prev, nowMs)) {
                log.warn("event=EMAIL_RESEND_RATE_LIMITER_DEGRADED reason={}", ex.getClass().getSimpleName());
            }
            synchronized (localLock) {
                pruneExpiredLocked(bucket, false);
                LocalCounter existing = localCounters.get(key);
                if (existing == null) {
                    if (localCounters.size() >= maxLocalKeys) {
                        return false;
                    }
                    existing = new LocalCounter(bucket, 0);
                    localCounters.put(key, existing);
                }
                existing.count += 1;
                return existing.count <= limit;
            }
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
        Iterator<Map.Entry<String, LocalCounter>> it = localCounters.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().bucket < currentBucket) {
                it.remove();
            }
        }
        lastPrunedBucket = currentBucket;
    }

    private static String normalizeKey(String value) {
        return (value == null || value.isBlank()) ? "unknown" : value.trim();
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    int localCounterSize() {
        synchronized (localLock) {
            return localCounters.size();
        }
    }

    private static final class LocalCounter {
        final long bucket;
        int count;

        LocalCounter(long bucket, int count) {
            this.bucket = bucket;
            this.count = count;
        }
    }
}
