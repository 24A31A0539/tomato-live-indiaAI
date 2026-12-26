package com.tomatolive.support.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;

/**
 * Configuration properties for AI customer support (POST /api/support/ask).
 */
@ConfigurationProperties(prefix = "app.support")
public record SupportProperties(
        String provider,
        int maxToolRounds,
        int maxToolCalls,
        OpenAiProperties openai,
        RateLimitProperties rateLimit,
        DelayProperties delay
) {
    public String resolvedProvider() {
        if (provider == null || provider.isBlank()) {
            return "MOCK";
        }
        return provider.trim().toUpperCase(Locale.ROOT);
    }

    public int resolvedMaxToolRounds() {
        return maxToolRounds <= 0 ? 4 : Math.min(maxToolRounds, 8);
    }

    public int resolvedMaxToolCalls() {
        return maxToolCalls <= 0 ? 8 : Math.min(maxToolCalls, 16);
    }

    public OpenAiProperties resolvedOpenAi() {
        return openai != null ? openai : new OpenAiProperties("https://api.openai.com", "", "", 3000, 10000, 20000, 400, null);
    }

    public RateLimitProperties resolvedRateLimit() {
        return rateLimit != null ? rateLimit : new RateLimitProperties(20, 60, 5, true);
    }

    public DelayProperties resolvedDelay() {
        return delay != null ? delay : new DelayProperties(180, 180, 300, 1200, 180, 600, 1.5, 900, 60, 2700);
    }

    public record OpenAiProperties(
            String baseUrl,
            String apiKey,
            String model,
            int connectTimeoutMs,
            int readTimeoutMs,
            int totalTimeoutMs,
            int maxOutputTokens,
            Double temperature
    ) {
        public String resolvedBaseUrl() {
            String url = (baseUrl == null || baseUrl.isBlank()) ? "https://api.openai.com" : baseUrl.trim();
            return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        }

        public int resolvedConnectTimeoutMs() {
            return connectTimeoutMs <= 0 ? 3000 : connectTimeoutMs;
        }

        public int resolvedReadTimeoutMs() {
            return readTimeoutMs <= 0 ? 10000 : readTimeoutMs;
        }

        public int resolvedTotalTimeoutMs() {
            return totalTimeoutMs <= 0 ? 20000 : totalTimeoutMs;
        }

        public int resolvedMaxOutputTokens() {
            return maxOutputTokens <= 0 ? 400 : maxOutputTokens;
        }

        /**
         * Returns true when the configured model family typically rejects the temperature parameter.
         */
        public boolean isReasoningModel() {
            if (model == null || model.isBlank()) {
                return false;
            }
            String m = model.trim().toLowerCase(Locale.ROOT);
            return m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") || m.startsWith("gpt-5");
        }

        /**
         * Sends temperature only when explicitly configured and supported by the configured model.
         */
        public Double effectiveTemperature() {
            if (temperature == null || isReasoningModel()) {
                return null;
            }
            return temperature;
        }
    }

    public record RateLimitProperties(
            int maxRequests,
            int windowSeconds,
            int degradedMaxPerInstance,
            boolean failOpenOnRedisError
    ) {
        public int resolvedMaxRequests() {
            return maxRequests <= 0 ? 20 : maxRequests;
        }

        public int resolvedWindowSeconds() {
            return windowSeconds <= 0 ? 60 : windowSeconds;
        }

        public int resolvedDegradedMaxPerInstance() {
            return degradedMaxPerInstance <= 0 ? 5 : degradedMaxPerInstance;
        }
    }

    /**
     * Operational delay heuristics — NOT guaranteed SLAs.
     */
    public record DelayProperties(
            long paymentPendingSeconds,
            long paymentProcessingSeconds,
            long acceptSeconds,
            long prepSeconds,
            long assignmentSeconds,
            long pickupSeconds,
            double transitFactor,
            long transitMinSeconds,
            long riderStaleSeconds,
            long unknownSeconds
    ) {
        public long resolvedPaymentPendingSeconds() { return paymentPendingSeconds <= 0 ? 180 : paymentPendingSeconds; }
        public long resolvedPaymentProcessingSeconds() { return paymentProcessingSeconds <= 0 ? 180 : paymentProcessingSeconds; }
        public long resolvedAcceptSeconds() { return acceptSeconds <= 0 ? 300 : acceptSeconds; }
        public long resolvedPrepSeconds() { return prepSeconds <= 0 ? 1200 : prepSeconds; }
        public long resolvedAssignmentSeconds() { return assignmentSeconds <= 0 ? 180 : assignmentSeconds; }
        public long resolvedPickupSeconds() { return pickupSeconds <= 0 ? 600 : pickupSeconds; }
        public double resolvedTransitFactor() { return transitFactor < 1.0 ? 1.5 : transitFactor; }
        public long resolvedTransitMinSeconds() { return transitMinSeconds <= 0 ? 900 : transitMinSeconds; }
        public long resolvedRiderStaleSeconds() { return riderStaleSeconds <= 0 ? 60 : riderStaleSeconds; }
        public long resolvedUnknownSeconds() { return unknownSeconds <= 0 ? 2700 : unknownSeconds; }
    }
}
