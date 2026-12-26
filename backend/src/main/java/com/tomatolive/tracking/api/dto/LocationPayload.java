package com.tomatolive.tracking.api.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record LocationPayload(
        BigDecimal lat,
        BigDecimal lng,
        Instant timestamp,
        boolean stale
) {
}
