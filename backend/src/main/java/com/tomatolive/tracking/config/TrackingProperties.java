package com.tomatolive.tracking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.tracking")
public record TrackingProperties(
        long heartbeatSeconds,
        long emitterTimeoutMs,
        long writeTimeoutMs,
        long subscribeAckTimeoutMs,
        long degradedResyncSeconds,
        int maxEmittersPerOrder,
        int maxTotalEmitters,
        int mailboxCapacity,
        int writerCoreThreads,
        int writerMaxThreads,
        int writerQueueCapacity,
        int milestoneMaxLen,
        long milestoneTtlSeconds,
        long locationTtlSeconds,
        double roadFactor,
        double avgSpeedKmh,
        long prepBufferSeconds,
        long searchBufferSeconds,
        long pickupBufferSeconds,
        double etaMinMoveMeters,
        long etaMinIntervalSeconds
) {
    public static TrackingProperties defaults() {
        return new TrackingProperties(
                15L, 1_800_000L, 10_000L, 2_000L, 15L,
                10, 5_000, 32, 4, 8, 2_000,
                100, 86_400L, 7_200L,
                1.3, 25.0, 900L, 300L, 120L, 100.0, 15L
        );
    }

    public long resolvedHeartbeatSeconds() {
        return Math.max(1L, heartbeatSeconds);
    }

    public long resolvedEmitterTimeoutMs() {
        return Math.max(5_000L, emitterTimeoutMs);
    }

    public long resolvedWriteTimeoutMs() {
        return Math.max(1_000L, writeTimeoutMs);
    }

    public long resolvedSubscribeAckTimeoutMs() {
        return Math.max(200L, subscribeAckTimeoutMs);
    }

    public long resolvedDegradedResyncSeconds() {
        return Math.max(2L, degradedResyncSeconds);
    }

    public int resolvedMaxEmittersPerOrder() {
        return Math.max(1, maxEmittersPerOrder);
    }

    public int resolvedMaxTotalEmitters() {
        return Math.max(1, maxTotalEmitters);
    }

    public int resolvedMailboxCapacity() {
        return Math.max(4, mailboxCapacity);
    }

    public int resolvedWriterCoreThreads() {
        return Math.max(1, writerCoreThreads);
    }

    public int resolvedWriterMaxThreads() {
        return Math.max(resolvedWriterCoreThreads(), writerMaxThreads);
    }

    public int resolvedWriterQueueCapacity() {
        return Math.max(16, writerQueueCapacity);
    }

    public int resolvedMilestoneMaxLen() {
        return Math.max(10, milestoneMaxLen);
    }

    public long resolvedMilestoneTtlSeconds() {
        return Math.max(60L, milestoneTtlSeconds);
    }

    public long resolvedLocationTtlSeconds() {
        return Math.max(60L, locationTtlSeconds);
    }

    public double resolvedRoadFactor() {
        return roadFactor <= 0 ? 1.3 : roadFactor;
    }

    public double resolvedAvgSpeedKmh() {
        return avgSpeedKmh <= 0 ? 25.0 : avgSpeedKmh;
    }
}
