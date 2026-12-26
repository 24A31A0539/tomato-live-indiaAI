package com.tomatolive.tracking.api.dto;

import java.util.UUID;

public record RiderTrackingPayload(
        UUID id,
        boolean online,
        LocationPayload location
) {
}
