package com.tomatolive.support.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Internal operations-oriented delay assessment.
 * MUST NEVER be serialized into customer HTTP responses or passed to the LLM prompt context.
 */
public record OpsDelayAssessment(
        UUID orderId,
        UUID riderId,
        boolean delayed,
        DelayReason primaryReason,
        List<DelayReason> secondaryReasons,
        DelayConfidence confidence,
        DelaySeverity severity,
        List<String> evidence,
        Map<String, Object> metrics,
        String recommendedActionOps,
        Instant evaluatedAt
) {
}
