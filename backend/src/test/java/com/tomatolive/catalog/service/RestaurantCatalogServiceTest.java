package com.tomatolive.catalog.service;

import com.tomatolive.catalog.api.dto.MenuItemRequest;
import com.tomatolive.catalog.api.dto.MenuItemResponse;
import com.tomatolive.catalog.domain.MenuItem;
import com.tomatolive.catalog.repository.MenuItemRepository;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RestaurantCatalogServiceTest {

    @Mock private RestaurantProfileRepository restaurantProfileRepository;
    @Mock private MenuItemRepository menuItemRepository;

    private RestaurantCatalogService service;

    @BeforeEach
    void setUp() {
        service = new RestaurantCatalogService(restaurantProfileRepository, menuItemRepository);
    }

    @Test
    void createMenuItemUsesExactBigDecimalScale() {
        UUID ownerId = UUID.randomUUID();
        RestaurantProfile restaurant = restaurant(ownerId, UUID.randomUUID(), "Spice");
        when(restaurantProfileRepository.findByUserId(ownerId)).thenReturn(Optional.of(restaurant));
        when(menuItemRepository.existsDuplicateName(restaurant.getId(), "Paneer Tikka")).thenReturn(false);
        when(menuItemRepository.save(any(MenuItem.class))).thenAnswer(inv -> {
            MenuItem m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            return m;
        });

        MenuItemResponse created = service.createMenuItem(ownerId, new MenuItemRequest(
                "Paneer Tikka", "Grilled paneer", "Starters",
                new BigDecimal("199.5"), "inr", null, true, true
        ));

        assertThat(created.price()).isEqualByComparingTo("199.50");
        assertThat(created.price().scale()).isEqualTo(2);
        assertThat(created.currency()).isEqualTo("INR");
    }

    @Test
    void createMenuItemRejectsDuplicateName() {
        UUID ownerId = UUID.randomUUID();
        RestaurantProfile restaurant = restaurant(ownerId, UUID.randomUUID(), "Spice");
        when(restaurantProfileRepository.findByUserId(ownerId)).thenReturn(Optional.of(restaurant));
        when(menuItemRepository.existsDuplicateName(restaurant.getId(), "Biryani")).thenReturn(true);

        assertThatThrownBy(() -> service.createMenuItem(ownerId, new MenuItemRequest(
                "Biryani", null, null, new BigDecimal("250.00"), "INR", null, false, true
        )))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("DUPLICATE_MENU_ITEM"));
    }

    @Test
    void ownerCannotModifyAnotherRestaurantsMenuItem() {
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        RestaurantProfile restA = restaurant(ownerA, UUID.randomUUID(), "Rest A");
        RestaurantProfile restB = restaurant(ownerB, UUID.randomUUID(), "Rest B");
        UUID itemId = UUID.randomUUID();
        MenuItem itemOfB = new MenuItem(restB, "Burger", null, "Fast Food",
                new BigDecimal("150.00"), "INR", null, false, true);
        ReflectionTestUtils.setField(itemOfB, "id", itemId);

        when(restaurantProfileRepository.findByUserId(ownerA)).thenReturn(Optional.of(restA));
        when(menuItemRepository.findById(itemId)).thenReturn(Optional.of(itemOfB));

        assertThatThrownBy(() -> service.updateMenuItemAvailability(ownerA, itemId, false))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> service.deleteMenuItem(ownerA, itemId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(menuItemRepository, never()).delete(any());
    }

    private RestaurantProfile restaurant(UUID ownerId, UUID restaurantId, String name) {
        User owner = new User(name.toLowerCase().replace(" ", "") + "@example.com", "hash", "Owner", null);
        ReflectionTestUtils.setField(owner, "id", ownerId);
        RestaurantProfile r = new RestaurantProfile(owner, name, "Addr", BigDecimal.TEN, BigDecimal.TEN);
        ReflectionTestUtils.setField(r, "id", restaurantId);
        return r;
    }
}
