package com.tomatolive.catalog.api.dto;

import java.util.List;

public record RestaurantMenuResponse(
        RestaurantResponse restaurant,
        List<MenuItemResponse> items
) {
}
