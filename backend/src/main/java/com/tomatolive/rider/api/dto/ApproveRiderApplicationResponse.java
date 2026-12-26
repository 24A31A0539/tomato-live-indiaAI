package com.tomatolive.rider.api.dto;

import java.util.UUID;

public record ApproveRiderApplicationResponse(
        RiderApplicationResponse application,
        UUID riderId
) {
}
