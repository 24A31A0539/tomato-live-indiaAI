package com.tomatolive.catalog.api.dto;

import java.util.UUID;

public record AdminApproveRestaurantApplicationResponse(
        AdminRestaurantApplicationResponse application,
        UUID restaurantId
) {
}
