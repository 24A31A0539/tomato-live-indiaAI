package com.tomatolive.catalog.api;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.catalog.api.dto.RestaurantMenuResponse;
import com.tomatolive.catalog.api.dto.RestaurantResponse;
import com.tomatolive.catalog.service.RestaurantCatalogService;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/restaurants")
public class PublicRestaurantController {

    private final RestaurantCatalogService catalogService;

    public PublicRestaurantController(RestaurantCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping
    public PageResponse<RestaurantResponse> listRestaurants(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "false") boolean openOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return catalogService.listPublicRestaurants(q, openOnly, page, size);
    }

    @GetMapping("/{restaurantId}")
    public RestaurantResponse getRestaurant(@PathVariable UUID restaurantId) {
        return catalogService.getPublicRestaurant(restaurantId);
    }

    @GetMapping("/{restaurantId}/menu")
    public RestaurantMenuResponse getMenu(
            @PathVariable UUID restaurantId,
            @RequestParam(defaultValue = "false") boolean availableOnly,
            @RequestParam(defaultValue = "false") boolean vegOnly,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String q
    ) {
        return catalogService.getPublicMenu(restaurantId, availableOnly, vegOnly, category, q);
    }
}
