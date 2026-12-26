package com.tomatolive.support.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.support.domain.DelayConfidence;
import com.tomatolive.support.domain.DelayReason;

import java.time.Instant;

/**
 * Customer-safe delay summary. Contains NO internal dispatch errors, retry counts,
 * database internals, rider identifiers, or operational recommendations.
 */
public record CustomerDelayView(
        @JsonProperty("is_delayed") boolean delayed,
        @JsonProperty("reason") DelayReason reason,
        @JsonProperty("confidence") DelayConfidence confidence,
        @JsonProperty("summary") String summary,
        @JsonProperty("evaluated_at") Instant evaluatedAt
) {
}
