package com.tomatolive.rider.api.dto;

import java.util.UUID;

public record AdminApproveRiderApplicationResponse(
        AdminRiderApplicationResponse application,
        UUID riderId
) {
}
