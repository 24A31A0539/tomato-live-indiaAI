package com.tomatolive.catalog.api;

import com.tomatolive.catalog.api.dto.MenuItemRequest;
import com.tomatolive.catalog.api.dto.MenuItemResponse;
import com.tomatolive.catalog.api.dto.RestaurantResponse;
import com.tomatolive.catalog.api.dto.UpdateMenuItemAvailabilityRequest;
import com.tomatolive.catalog.api.dto.UpdateRestaurantOpenRequest;
import com.tomatolive.catalog.api.dto.UpdateRestaurantProfileRequest;
import com.tomatolive.catalog.service.RestaurantCatalogService;
import com.tomatolive.identity.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/restaurant")
public class OwnerRestaurantController {

    private final RestaurantCatalogService catalogService;

    public OwnerRestaurantController(RestaurantCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping("/profile")
    public RestaurantResponse getProfile(@AuthenticationPrincipal AuthenticatedUser owner) {
        return catalogService.getOwnerProfile(owner.userId());
    }

    @PutMapping("/profile")
    public RestaurantResponse updateProfile(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @Valid @RequestBody UpdateRestaurantProfileRequest req
    ) {
        return catalogService.updateOwnerProfile(owner.userId(), req);
    }

    @PatchMapping("/profile/open")
    public RestaurantResponse setOpen(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @Valid @RequestBody UpdateRestaurantOpenRequest req
    ) {
        return catalogService.updateOwnerOpenStatus(owner.userId(), req.open());
    }

    @GetMapping("/menu/items")
    public List<MenuItemResponse> listItems(@AuthenticationPrincipal AuthenticatedUser owner) {
        return catalogService.listOwnerMenuItems(owner.userId());
    }

    @PostMapping("/menu/items")
    public ResponseEntity<MenuItemResponse> addItem(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @Valid @RequestBody MenuItemRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(catalogService.createMenuItem(owner.userId(), req));
    }

    @PutMapping("/menu/items/{itemId}")
    public MenuItemResponse editItem(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @PathVariable UUID itemId,
            @Valid @RequestBody MenuItemRequest req
    ) {
        return catalogService.updateMenuItem(owner.userId(), itemId, req);
    }

    @PatchMapping("/menu/items/{itemId}/availability")
    public MenuItemResponse toggleAvailability(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateMenuItemAvailabilityRequest req
    ) {
        return catalogService.updateMenuItemAvailability(owner.userId(), itemId, req.isAvailable());
    }

    @DeleteMapping("/menu/items/{itemId}")
    public ResponseEntity<Void> removeItem(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @PathVariable UUID itemId
    ) {
        catalogService.deleteMenuItem(owner.userId(), itemId);
        return ResponseEntity.noContent().build();
    }
}
