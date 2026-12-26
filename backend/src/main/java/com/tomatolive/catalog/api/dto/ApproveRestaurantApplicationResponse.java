package com.tomatolive.catalog.api.dto;

import java.util.UUID;

public record ApproveRestaurantApplicationResponse(
        RestaurantApplicationResponse application,
        UUID restaurantId
) {
}
