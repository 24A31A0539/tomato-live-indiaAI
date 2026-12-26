package com.tomatolive.order.service;

import com.tomatolive.catalog.domain.MenuItem;
import com.tomatolive.catalog.repository.MenuItemRepository;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.order.api.dto.CreateOrderRequest;
import com.tomatolive.order.api.dto.OrderResponse;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private CustomerProfileRepository customerProfileRepository;
    @Mock private RestaurantProfileRepository restaurantProfileRepository;
    @Mock private MenuItemRepository menuItemRepository;
    @Mock private OrderRepository orderRepository;

    private OrderTransactionalService txService;
    private OrderService orderService;

    private UUID userId;
    private UUID customerId;
    private UUID restaurantId;
    private UUID menuItemId;
    private User user;
    private CustomerProfile customer;
    private RestaurantProfile restaurant;
    private MenuItem menuItem;

    @BeforeEach
    void setUp() {
        txService = new OrderTransactionalService(
                userRepository, customerProfileRepository, restaurantProfileRepository,
                menuItemRepository, orderRepository
        );
        orderService = new OrderService(txService);

        userId = UUID.randomUUID();
        customerId = UUID.randomUUID();
        restaurantId = UUID.randomUUID();
        menuItemId = UUID.randomUUID();

        user = new User("cust@example.com", "hash", "Customer", null);
        user.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(user, "id", userId);

        customer = new CustomerProfile(user, "Default Home",
                new BigDecimal("17.385000"), new BigDecimal("78.486700"));
        ReflectionTestUtils.setField(customer, "id", customerId);

        User owner = new User("owner@example.com", "hash", "Owner", null);
        owner.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(owner, "id", UUID.randomUUID());

        restaurant = new RestaurantProfile(owner, "Spice Hub", "10 Main St",
                new BigDecimal("17.400000"), new BigDecimal("78.480000"));
        ReflectionTestUtils.setField(restaurant, "id", restaurantId);

        menuItem = new MenuItem(restaurant, "Biryani", "Hot", "Main",
                new BigDecimal("249.50"), "INR", null, false, true);
        ReflectionTestUtils.setField(menuItem, "id", menuItemId);
    }

    @Test
    void createsOrderUsingDbPriceAndDefaultsWithInitialStates() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(customerProfileRepository.findByUserId(userId)).thenReturn(Optional.of(customer));
        when(customerProfileRepository.findById(customerId)).thenReturn(Optional.of(customer));
        when(orderRepository.findByCustomerIdAndIdempotencyKey(customerId, "key-1")).thenReturn(Optional.empty());
        when(restaurantProfileRepository.findPublicById(restaurantId, UserStatus.SUSPENDED, RoleName.RESTAURANT))
                .thenReturn(Optional.of(restaurant));
        when(menuItemRepository.findAllById(List.of(menuItemId))).thenReturn(List.of(menuItem));
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", UUID.randomUUID());
            return o;
        });

        CreateOrderRequest req = new CreateOrderRequest(
                restaurantId,
                List.of(new CreateOrderRequest.OrderItemInput(menuItemId, 2)),
                null, null, null
        );
        OrderCreationResult result = orderService.createOrder(userId, "key-1", req);

        assertThat(result.replay()).isFalse();
        OrderResponse order = result.order();
        assertThat(order.status()).isEqualTo(OrderStatus.PLACED);
        assertThat(order.paymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(order.dispatchStatus()).isEqualTo(DispatchStatus.IDLE);
        assertThat(order.totalAmount()).isEqualByComparingTo("499.00");
        assertThat(order.deliveryAddress()).isEqualTo("Default Home");
        assertThat(order.items().get(0).itemName()).isEqualTo("Biryani");
        assertThat(order.items().get(0).unitPrice()).isEqualByComparingTo("249.50");
        assertThat(order.items().get(0).lineTotal()).isEqualByComparingTo("499.00");
    }

    @Test
    void rejectsMissingDeliveryAddressWhenProfileHasNoDefault() {
        CustomerProfile noAddr = new CustomerProfile(user);
        ReflectionTestUtils.setField(noAddr, "id", customerId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(customerProfileRepository.findByUserId(userId)).thenReturn(Optional.of(noAddr));

        CreateOrderRequest req = new CreateOrderRequest(
                restaurantId,
                List.of(new CreateOrderRequest.OrderItemInput(menuItemId, 1)),
                "   ", null, null
        );

        assertThatThrownBy(() -> orderService.createOrder(userId, "key-addr", req))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("DELIVERY_ADDRESS_REQUIRED"));
    }

    @Test
    void rejectsUnverifiedCustomer() {
        User unverified = new User("u2@example.com", "hash", "U2", null);
        ReflectionTestUtils.setField(unverified, "id", userId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(unverified));

        CreateOrderRequest req = new CreateOrderRequest(
                restaurantId,
                List.of(new CreateOrderRequest.OrderItemInput(menuItemId, 1)),
                "Addr", null, null
        );

        assertThatThrownBy(() -> orderService.createOrder(userId, "key-u", req))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(a.getCode()).isEqualTo("EMAIL_VERIFICATION_REQUIRED");
                });
    }

    @Test
    void rejectsClosedRestaurantUnavailableItemAndWrongRestaurant() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(customerProfileRepository.findByUserId(userId)).thenReturn(Optional.of(customer));
        when(customerProfileRepository.findById(customerId)).thenReturn(Optional.of(customer));
        when(orderRepository.findByCustomerIdAndIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(restaurantProfileRepository.findPublicById(restaurantId, UserStatus.SUSPENDED, RoleName.RESTAURANT))
                .thenReturn(Optional.of(restaurant));

        CreateOrderRequest req = new CreateOrderRequest(
                restaurantId,
                List.of(new CreateOrderRequest.OrderItemInput(menuItemId, 1)),
                "Addr", null, null
        );

        restaurant.setOpen(false);
        assertThatThrownBy(() -> orderService.createOrder(userId, "k-closed", req))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("RESTAURANT_CLOSED"));

        restaurant.setOpen(true);
        menuItem.setAvailable(false);
        when(menuItemRepository.findAllById(List.of(menuItemId))).thenReturn(List.of(menuItem));
        assertThatThrownBy(() -> orderService.createOrder(userId, "k-unavail", req))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("MENU_ITEM_UNAVAILABLE"));

        RestaurantProfile otherRest = new RestaurantProfile(
                user, "Other", "Addr", BigDecimal.ONE, BigDecimal.ONE);
        ReflectionTestUtils.setField(otherRest, "id", UUID.randomUUID());
        MenuItem foreignItem = new MenuItem(otherRest, "Pizza", null, null,
                new BigDecimal("199.00"), "INR", null, true, true);
        ReflectionTestUtils.setField(foreignItem, "id", menuItemId);
        when(menuItemRepository.findAllById(List.of(menuItemId))).thenReturn(List.of(foreignItem));
        assertThatThrownBy(() -> orderService.createOrder(userId, "k-foreign", req))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("ITEM_WRONG_RESTAURANT"));
    }

    @Test
    void idempotentReplayReturnsOriginalAndDifferentPayloadReturns409() {
        CreateOrderRequest req = new CreateOrderRequest(
                restaurantId,
                List.of(new CreateOrderRequest.OrderItemInput(menuItemId, 1)),
                "12 Main St", null, null
        );
        String hash = OrderRequestHasher.hash(restaurantId, req.items(), "12 Main St",
                customer.getDefaultLatitude(), customer.getDefaultLongitude());
        Order existing = new Order(customer, restaurant, "INR", new BigDecimal("249.50"),
                "12 Main St", customer.getDefaultLatitude(), customer.getDefaultLongitude(), "key-dup", hash);
        ReflectionTestUtils.setField(existing, "id", UUID.randomUUID());

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(customerProfileRepository.findByUserId(userId)).thenReturn(Optional.of(customer));
        when(orderRepository.findByCustomerIdAndIdempotencyKey(customerId, "key-dup"))
                .thenReturn(Optional.of(existing));

        OrderCreationResult replay = orderService.createOrder(userId, "key-dup", req);
        assertThat(replay.replay()).isTrue();
        assertThat(replay.order().id()).isEqualTo(existing.getId());

        CreateOrderRequest changed = new CreateOrderRequest(
                restaurantId,
                List.of(new CreateOrderRequest.OrderItemInput(menuItemId, 3)),
                "12 Main St", null, null
        );
        assertThatThrownBy(() -> orderService.createOrder(userId, "key-dup", changed))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(a.getCode()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT");
                });
    }

    @Test
    void concurrentDuplicateRecoversViaFreshRead() {
        CreateOrderRequest req = new CreateOrderRequest(
                restaurantId,
                List.of(new CreateOrderRequest.OrderItemInput(menuItemId, 1)),
                "12 Main St", null, null
        );
        String hash = OrderRequestHasher.hash(restaurantId, req.items(), "12 Main St",
                customer.getDefaultLatitude(), customer.getDefaultLongitude());
        Order winner = new Order(customer, restaurant, "INR", new BigDecimal("249.50"),
                "12 Main St", customer.getDefaultLatitude(), customer.getDefaultLongitude(), "key-race", hash);
        ReflectionTestUtils.setField(winner, "id", UUID.randomUUID());

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(customerProfileRepository.findByUserId(userId)).thenReturn(Optional.of(customer));
        when(customerProfileRepository.findById(customerId)).thenReturn(Optional.of(customer));
        when(restaurantProfileRepository.findPublicById(restaurantId, UserStatus.SUSPENDED, RoleName.RESTAURANT))
                .thenReturn(Optional.of(restaurant));
        when(menuItemRepository.findAllById(List.of(menuItemId))).thenReturn(List.of(menuItem));
        when(orderRepository.findByCustomerIdAndIdempotencyKey(customerId, "key-race"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(orderRepository.saveAndFlush(any(Order.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key violates uq_orders_customer_idempotency_key"));

        OrderCreationResult result = orderService.createOrder(userId, "key-race", req);
        assertThat(result.replay()).isTrue();
        assertThat(result.order().id()).isEqualTo(winner.getId());
    }

    @Test
    void crossCustomerAccessThrows403() {
        UUID orderId = UUID.randomUUID();
        User otherUser = new User("other@example.com", "hash", "Other", null);
        CustomerProfile otherCustomer = new CustomerProfile(otherUser);
        ReflectionTestUtils.setField(otherCustomer, "id", UUID.randomUUID());
        Order othersOrder = new Order(otherCustomer, restaurant, "INR", BigDecimal.TEN,
                "Other Addr", null, null, "ok", "0".repeat(64));
        ReflectionTestUtils.setField(othersOrder, "id", orderId);

        when(customerProfileRepository.findByUserId(userId)).thenReturn(Optional.of(customer));
        when(orderRepository.findWithDetailsById(orderId)).thenReturn(Optional.of(othersOrder));

        assertThatThrownBy(() -> orderService.getMyOrder(userId, orderId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
