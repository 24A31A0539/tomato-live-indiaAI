package com.tomatolive.catalog.api.dto;

import com.tomatolive.catalog.domain.MenuItem;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record MenuItemResponse(
        UUID id,
        UUID restaurantId,
        String name,
        String description,
        String category,
        BigDecimal price,
        String currency,
        String imageUrl,
        boolean isVeg,
        boolean isAvailable,
        Instant createdAt,
        Instant updatedAt
) {
    public static MenuItemResponse from(MenuItem item) {
        return new MenuItemResponse(
                item.getId(),
                item.getRestaurant().getId(),
                item.getName(),
                item.getDescription(),
                item.getCategory(),
                item.getPrice(),
                item.getCurrency(),
                item.getImageUrl(),
                item.isVeg(),
                item.isAvailable(),
                item.getCreatedAt(),
                item.getUpdatedAt()
        );
    }
}
