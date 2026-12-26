package com.tomatolive.catalog.service;

import com.tomatolive.catalog.api.dto.MenuItemRequest;
import com.tomatolive.catalog.api.dto.MenuItemResponse;
import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.catalog.api.dto.RestaurantMenuResponse;
import com.tomatolive.catalog.api.dto.RestaurantResponse;
import com.tomatolive.catalog.api.dto.UpdateRestaurantProfileRequest;
import com.tomatolive.catalog.domain.MenuItem;
import com.tomatolive.catalog.repository.MenuItemRepository;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class RestaurantCatalogService {

    private static final int MAX_PAGE_SIZE = 50;

    private final RestaurantProfileRepository restaurantProfileRepository;
    private final MenuItemRepository menuItemRepository;

    public RestaurantCatalogService(
            RestaurantProfileRepository restaurantProfileRepository,
            MenuItemRepository menuItemRepository
    ) {
        this.restaurantProfileRepository = restaurantProfileRepository;
        this.menuItemRepository = menuItemRepository;
    }

    @Transactional(readOnly = true)
    public RestaurantResponse getOwnerProfile(UUID ownerUserId) {
        return RestaurantResponse.from(requireOwnedRestaurant(ownerUserId));
    }

    @Transactional
    public RestaurantResponse updateOwnerProfile(UUID ownerUserId, UpdateRestaurantProfileRequest req) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        restaurant.updateDetails(
                req.restaurantName(),
                req.description(),
                req.contactPhone(),
                req.addressLine(),
                req.latitude(),
                req.longitude(),
                req.open()
        );
        return RestaurantResponse.from(restaurantProfileRepository.save(restaurant));
    }

    @Transactional
    public RestaurantResponse updateOwnerOpenStatus(UUID ownerUserId, boolean open) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        restaurant.setOpen(open);
        return RestaurantResponse.from(restaurantProfileRepository.save(restaurant));
    }

    @Transactional(readOnly = true)
    public List<MenuItemResponse> listOwnerMenuItems(UUID ownerUserId) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        return menuItemRepository.findByRestaurantIdOrderByCategoryAscNameAsc(restaurant.getId()).stream()
                .map(MenuItemResponse::from)
                .toList();
    }

    @Transactional
    public MenuItemResponse createMenuItem(UUID ownerUserId, MenuItemRequest req) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        if (menuItemRepository.existsDuplicateName(restaurant.getId(), req.name())) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_MENU_ITEM",
                    "A menu item with this name already exists for this restaurant.");
        }

        MenuItem item = new MenuItem(
                restaurant,
                req.name(),
                req.description(),
                req.category(),
                req.price(),
                req.currency(),
                req.imageUrl(),
                req.resolvedVeg(),
                req.resolvedAvailable()
        );
        return MenuItemResponse.from(menuItemRepository.save(item));
    }

    @Transactional
    public MenuItemResponse updateMenuItem(UUID ownerUserId, UUID itemId, MenuItemRequest req) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        MenuItem item = requireOwnedMenuItem(restaurant.getId(), itemId);

        if (menuItemRepository.existsDuplicateNameExcludingId(restaurant.getId(), itemId, req.name())) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_MENU_ITEM",
                    "A menu item with this name already exists for this restaurant.");
        }

        item.update(
                req.name(),
                req.description(),
                req.category(),
                req.price(),
                req.currency(),
                req.imageUrl(),
                req.resolvedVeg(),
                req.resolvedAvailable()
        );
        return MenuItemResponse.from(menuItemRepository.save(item));
    }

    @Transactional
    public MenuItemResponse updateMenuItemAvailability(UUID ownerUserId, UUID itemId, boolean available) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        MenuItem item = requireOwnedMenuItem(restaurant.getId(), itemId);
        item.setAvailable(available);
        return MenuItemResponse.from(menuItemRepository.save(item));
    }

    @Transactional
    public void deleteMenuItem(UUID ownerUserId, UUID itemId) {
        RestaurantProfile restaurant = requireOwnedRestaurant(ownerUserId);
        MenuItem item = requireOwnedMenuItem(restaurant.getId(), itemId);
        menuItemRepository.delete(item);
    }

    @Transactional(readOnly = true)
    public PageResponse<RestaurantResponse> listPublicRestaurants(String query, boolean openOnly, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        String cleanedQuery = (query == null) ? "" : query.trim();
        Page<RestaurantProfile> result = restaurantProfileRepository.findPublicRestaurants(
                UserStatus.SUSPENDED,
                RoleName.RESTAURANT,
                openOnly,
                cleanedQuery,
                pageable
        );
        return new PageResponse<>(
                result.getContent().stream().map(RestaurantResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public RestaurantResponse getPublicRestaurant(UUID restaurantId) {
        RestaurantProfile restaurant = restaurantProfileRepository
                .findPublicById(restaurantId, UserStatus.SUSPENDED, RoleName.RESTAURANT)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND",
                        "Restaurant not found."));
        return RestaurantResponse.from(restaurant);
    }

    @Transactional(readOnly = true)
    public RestaurantMenuResponse getPublicMenu(
            UUID restaurantId,
            boolean availableOnly,
            boolean vegOnly,
            String category,
            String query
    ) {
        RestaurantProfile restaurant = restaurantProfileRepository
                .findPublicById(restaurantId, UserStatus.SUSPENDED, RoleName.RESTAURANT)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND",
                        "Restaurant not found."));

        String cleanedCategory = (category == null) ? "" : category.trim();
        String cleanedQuery = (query == null) ? "" : query.trim();
        List<MenuItemResponse> items = menuItemRepository.findPublicMenuItems(
                        restaurant.getId(),
                        availableOnly,
                        vegOnly,
                        cleanedCategory,
                        cleanedQuery
                ).stream()
                .map(MenuItemResponse::from)
                .toList();
        return new RestaurantMenuResponse(RestaurantResponse.from(restaurant), items);
    }

    private RestaurantProfile requireOwnedRestaurant(UUID ownerUserId) {
        return restaurantProfileRepository.findByUserId(ownerUserId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND",
                        "No restaurant profile is linked to this account."));
    }

    private MenuItem requireOwnedMenuItem(UUID restaurantId, UUID itemId) {
        MenuItem item = menuItemRepository.findById(itemId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MENU_ITEM_NOT_FOUND",
                        "Menu item not found."));
        if (!item.getRestaurant().getId().equals(restaurantId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to modify this menu item.");
        }
        return item;
    }
}
