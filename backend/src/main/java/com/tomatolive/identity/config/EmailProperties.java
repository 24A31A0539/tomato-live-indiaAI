package com.tomatolive.identity.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.Locale;

/**
 * Configuration properties for email verification OTPs, Brevo delivery, and resend rate limits.
 */
@ConfigurationProperties(prefix = "app.email")
public record EmailProperties(
        String provider,
        long verificationTokenTtlSeconds,
        long otpTtlSeconds,
        int otpMaxAttempts,
        String publicBaseUrl,
        BrevoProperties brevo,
        ResendRateLimitProperties resendRateLimit
) {
    @ConstructorBinding
    public EmailProperties {
    }

    /**
     * Backward-compatible 5-arg constructor for tests using legacy signature.
     */
    public EmailProperties(
            String provider,
            long verificationTokenTtlSeconds,
            String publicBaseUrl,
            BrevoProperties brevo,
            ResendRateLimitProperties resendRateLimit
    ) {
        this(provider, verificationTokenTtlSeconds, 300L, 5, publicBaseUrl, brevo, resendRateLimit);
    }

    public String resolvedProvider() {
        if (provider == null || provider.isBlank()) {
            return "DISABLED";
        }
        return provider.trim().toUpperCase(Locale.ROOT);
    }

    public long resolvedTokenTtlSeconds() {
        return verificationTokenTtlSeconds <= 0 ? 1800L : verificationTokenTtlSeconds;
    }

    public long resolvedOtpTtlSeconds() {
        return otpTtlSeconds <= 0 ? 300L : otpTtlSeconds;
    }

    public int resolvedOtpMaxAttempts() {
        return otpMaxAttempts <= 0 ? 5 : otpMaxAttempts;
    }

    public String resolvedPublicBaseUrl() {
        String url = (publicBaseUrl == null || publicBaseUrl.isBlank())
                ? "http://localhost:8081"
                : publicBaseUrl.trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    public BrevoProperties resolvedBrevo() {
        return brevo != null ? brevo : new BrevoProperties("https://api.brevo.com", "", "", "Tomato Live", 3000, 8000);
    }

    public ResendRateLimitProperties resolvedResendRateLimit() {
        return resendRateLimit != null ? resendRateLimit : new ResendRateLimitProperties(10, 3, 900);
    }

    public record BrevoProperties(
            String baseUrl,
            String apiKey,
            String senderEmail,
            String senderName,
            int connectTimeoutMs,
            int readTimeoutMs
    ) {
        public String resolvedBaseUrl() {
            String url = (baseUrl == null || baseUrl.isBlank()) ? "https://api.brevo.com" : baseUrl.trim();
            return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        }

        public String resolvedSenderName() {
            return (senderName == null || senderName.isBlank()) ? "Tomato Live" : senderName.trim();
        }

        public int resolvedConnectTimeoutMs() {
            return connectTimeoutMs <= 0 ? 3000 : connectTimeoutMs;
        }

        public int resolvedReadTimeoutMs() {
            return readTimeoutMs <= 0 ? 8000 : readTimeoutMs;
        }
    }

    public record ResendRateLimitProperties(
            int maxPerIp,
            int maxPerEmail,
            int windowSeconds
    ) {
        public int resolvedMaxPerIp() { return maxPerIp <= 0 ? 10 : maxPerIp; }
        public int resolvedMaxPerEmail() { return maxPerEmail <= 0 ? 3 : maxPerEmail; }
        public int resolvedWindowSeconds() { return windowSeconds <= 0 ? 900 : windowSeconds; }
    }
}
