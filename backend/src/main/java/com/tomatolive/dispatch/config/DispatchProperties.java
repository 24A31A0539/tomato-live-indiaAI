package com.tomatolive.dispatch.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "app.dispatch")
public record DispatchProperties(
        boolean workerEnabled,
        boolean outboxRelayEnabled,
        boolean schedulingEnabled,
        int offerBatchSize,
        double radiusKm,
        int geoCandidateLimit,
        long offerExpirySeconds,
        long riderOfflineSeconds,
        long locationFutureSkewSeconds,
        int attentionRetryThreshold,
        String streamKey,
        String consumerGroup,
        int consumerConcurrency,
        long retryJitterMaxMs
) {
    @ConstructorBinding
    public DispatchProperties {
    }

    /**
     * Backward-compatible 12-argument constructor keeping existing tests unchanged.
     */
    public DispatchProperties(
            boolean workerEnabled,
            boolean outboxRelayEnabled,
            boolean schedulingEnabled,
            int offerBatchSize,
            double radiusKm,
            int geoCandidateLimit,
            long offerExpirySeconds,
            long riderOfflineSeconds,
            long locationFutureSkewSeconds,
            int attentionRetryThreshold,
            String streamKey,
            String consumerGroup
    ) {
        this(
                workerEnabled,
                outboxRelayEnabled,
                schedulingEnabled,
                offerBatchSize,
                radiusKm,
                geoCandidateLimit,
                offerExpirySeconds,
                riderOfflineSeconds,
                locationFutureSkewSeconds,
                attentionRetryThreshold,
                streamKey,
                consumerGroup,
                4,
                1000L
        );
    }

    public int resolvedOfferBatchSize() {
        return Math.max(1, offerBatchSize);
    }

    public int resolvedGeoCandidateLimit() {
        return Math.max(resolvedOfferBatchSize(), geoCandidateLimit);
    }

    public long resolvedRiderOfflineMillis() {
        return Math.max(1, riderOfflineSeconds) * 1000L;
    }

    public String resolvedStreamKey() {
        return (streamKey == null || streamKey.isBlank()) ? "stream:dispatch:orders" : streamKey.trim();
    }

    public String resolvedConsumerGroup() {
        return (consumerGroup == null || consumerGroup.isBlank()) ? "dispatch-workers" : consumerGroup.trim();
    }

    public int resolvedConsumerConcurrency() {
        return Math.max(1, consumerConcurrency);
    }

    public long resolvedRetryJitterMaxMs() {
        return Math.max(0L, retryJitterMaxMs);
    }
}
