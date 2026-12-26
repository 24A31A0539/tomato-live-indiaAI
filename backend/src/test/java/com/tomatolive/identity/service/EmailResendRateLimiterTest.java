package com.tomatolive.identity.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.config.EmailProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EmailResendRateLimiterTest {

    @Mock private StringRedisTemplate redisTemplate;

    private EmailProperties props(int maxPerIp, int maxPerEmail, int windowSeconds) {
        return new EmailProperties(
                "DISABLED", 1800L, "http://localhost:8081", null,
                new EmailProperties.ResendRateLimitProperties(maxPerIp, maxPerEmail, windowSeconds)
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void ipQuotaThrows429WhileEmailQuotaReturnsFalseSilently() {
        EmailResendRateLimiter limiter = new EmailResendRateLimiter(redisTemplate, props(10, 3, 900));
        Instant now = Instant.parse("2026-12-23T10:00:00Z");

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenReturn(10L, 11L, 3L, 4L);

        limiter.checkIpAllowed("10.0.0.1", now);
        assertThatThrownBy(() -> limiter.checkIpAllowed("10.0.0.1", now))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(a.getCode()).isEqualTo("EMAIL_RESEND_RATE_LIMITED");
                });

        assertThat(limiter.checkEmailAllowedSilently("a@example.com", now)).isTrue();
        assertThat(limiter.checkEmailAllowedSilently("a@example.com", now)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureUsesBoundedExpiringLocalFallbackAndRecovers() {
        EmailResendRateLimiter limiter = new EmailResendRateLimiter(redisTemplate, props(2, 2, 900), 2);
        Instant t1 = Instant.parse("2026-12-23T10:00:00Z");
        Instant t2 = t1.plusSeconds(900);

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenThrow(new RedisConnectionFailureException("down"));

        assertThat(limiter.checkEmailAllowedSilently("u1@example.com", t1)).isTrue();
        assertThat(limiter.checkEmailAllowedSilently("u2@example.com", t1)).isTrue();
        // Capacity exhausted (maxLocalKeys=2) -> fail closed without unbounded growth
        assertThat(limiter.checkEmailAllowedSilently("u3@example.com", t1)).isFalse();
        assertThat(limiter.localCounterSize()).isEqualTo(2);

        // Next window bucket prunes expired entries proactively
        assertThat(limiter.checkEmailAllowedSilently("u3@example.com", t2)).isTrue();
        assertThat(limiter.localCounterSize()).isEqualTo(1);

        // Redis recovers -> normal path works and clears stale local entries
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenReturn(1L);
        assertThat(limiter.checkEmailAllowedSilently("u4@example.com", t2.plusSeconds(900))).isTrue();
        assertThat(limiter.localCounterSize()).isZero();
    }
}
