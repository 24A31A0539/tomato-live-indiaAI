package com.tomatolive.support.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.support.config.SupportProperties;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SupportRateLimiterTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    @SuppressWarnings("unchecked")
    @Test
    void enforcesRedisFixedWindowQuota() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SupportProperties props = new SupportProperties(
                "MOCK", 4, 8, null,
                new SupportProperties.RateLimitProperties(2, 60, 1, true),
                null
        );
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenReturn(1L, 2L, 3L);

        SupportRateLimiter limiter = new SupportRateLimiter(redis, props);
        UUID customerId = UUID.randomUUID();

        assertThatCode(() -> limiter.checkAllowed(customerId, NOW)).doesNotThrowAnyException();
        assertThatCode(() -> limiter.checkAllowed(customerId, NOW)).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.checkAllowed(customerId, NOW))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException ae = (ApiException) ex;
                    assertThat(ae.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ae.getCode()).isEqualTo("SUPPORT_RATE_LIMITED");
                });
    }

    @SuppressWarnings("unchecked")
    @Test
    void degradesToTighterPerInstanceCapWhenRedisUnavailableAndFailOpenTrue() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenThrow(new RedisConnectionFailureException("down"));

        SupportProperties props = new SupportProperties(
                "MOCK", 4, 8, null,
                new SupportProperties.RateLimitProperties(20, 60, 2, true),
                null
        );
        SupportRateLimiter limiter = new SupportRateLimiter(redis, props);
        UUID customerId = UUID.randomUUID();

        assertThatCode(() -> limiter.checkAllowed(customerId, NOW)).doesNotThrowAnyException();
        assertThatCode(() -> limiter.checkAllowed(customerId, NOW)).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.checkAllowed(customerId, NOW))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }

    @SuppressWarnings("unchecked")
    @Test
    void strictlyBoundsLocalKeysWithinSameWindowAndRejectsNewKeysAtCapacity() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenThrow(new RedisConnectionFailureException("down"));

        SupportProperties props = new SupportProperties(
                "MOCK", 4, 8, null,
                new SupportProperties.RateLimitProperties(20, 60, 2, true),
                null
        );
        SupportRateLimiter limiter = new SupportRateLimiter(redis, props, 2);

        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID c3 = UUID.randomUUID();

        assertThatCode(() -> limiter.checkAllowed(c1, NOW)).doesNotThrowAnyException();
        assertThatCode(() -> limiter.checkAllowed(c2, NOW)).doesNotThrowAnyException();
        assertThat(limiter.localCounterSize()).isEqualTo(2);

        // New customer inside the same active window must be rejected without growing the map
        assertThatThrownBy(() -> limiter.checkAllowed(c3, NOW))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        assertThat(limiter.localCounterSize()).isEqualTo(2);

        // Existing tracked customer still gets its remaining allowed request in that window
        assertThatCode(() -> limiter.checkAllowed(c1, NOW)).doesNotThrowAnyException();
    }

    @SuppressWarnings("unchecked")
    @Test
    void expiresOldBucketsOnRolloverAndPurgesStaleEntriesOnRedisRecovery() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SupportProperties props = new SupportProperties(
                "MOCK", 4, 8, null,
                new SupportProperties.RateLimitProperties(20, 60, 2, true),
                null
        );
        SupportRateLimiter limiter = new SupportRateLimiter(redis, props, 2);
        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID c3 = UUID.randomUUID();

        // Redis down in bucket 1
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenThrow(new RedisConnectionFailureException("down"));
        limiter.checkAllowed(c1, NOW);
        limiter.checkAllowed(c2, NOW);
        assertThat(limiter.localCounterSize()).isEqualTo(2);

        // Next window (rollover) proactively expires old bucket entries and frees capacity
        Instant nextWindow = NOW.plusSeconds(65);
        assertThatCode(() -> limiter.checkAllowed(c3, nextWindow)).doesNotThrowAnyException();
        assertThat(limiter.localCounterSize()).isEqualTo(1);

        // Redis recovers in the following window -> stale local entries purged immediately
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenReturn(1L);
        limiter.checkAllowed(c1, nextWindow.plusSeconds(65));
        assertThat(limiter.localCounterSize()).isZero();
    }

    @SuppressWarnings("unchecked")
    @Test
    void failsClosedWith503WhenRedisUnavailableAndFailOpenFalse() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenThrow(new RedisConnectionFailureException("down"));

        SupportProperties props = new SupportProperties(
                "MOCK", 4, 8, null,
                new SupportProperties.RateLimitProperties(20, 60, 5, false),
                null
        );
        SupportRateLimiter limiter = new SupportRateLimiter(redis, props);
        UUID customerId = UUID.randomUUID();

        assertThatThrownBy(() -> limiter.checkAllowed(customerId, NOW))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException ae = (ApiException) ex;
                    assertThat(ae.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ae.getCode()).isEqualTo("SUPPORT_RATE_LIMITER_UNAVAILABLE");
                });
    }
}
