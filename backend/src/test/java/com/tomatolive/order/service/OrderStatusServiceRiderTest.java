package com.tomatolive.order.service;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.dispatch.repository.OutboxEventRepository;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.domain.VehicleType;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.api.dto.OrderResponse;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.OrderStatusHistory;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderStatusHistoryRepository;
import com.tomatolive.rider.api.dto.RiderOrderResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderStatusServiceRiderTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderStatusHistoryRepository statusHistoryRepository;
    @Mock private RestaurantProfileRepository restaurantProfileRepository;
    @Mock private RiderProfileRepository riderProfileRepository;
    @Mock private UserRepository userRepository;
    @Mock private DispatchJobRepository dispatchJobRepository;
    @Mock private OutboxEventRepository outboxEventRepository;

    private OrderStatusService service;
    private UUID riderUserId;
    private UUID riderId;
    private UUID orderId;
    private User riderUser;
    private RiderProfile rider;
    private Order order;

    @BeforeEach
    void setUp() {
        service = new OrderStatusService(
                orderRepository,
                statusHistoryRepository,
                restaurantProfileRepository,
                riderProfileRepository,
                userRepository,
                dispatchJobRepository,
                outboxEventRepository
        );

        riderUserId = UUID.randomUUID();
        riderId = UUID.randomUUID();
        orderId = UUID.randomUUID();

        riderUser = new User("rider@example.com", "hash", "Rider", null);
        riderUser.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(riderUser, "id", riderUserId);

        rider = new RiderProfile(riderUser, VehicleType.BIKE, 2);
        ReflectionTestUtils.setField(rider, "id", riderId);
        // Simulate accepted offer holding 1 active capacity
        rider.reserveCapacity();
        rider.promoteReservedToActive();

        User owner = new User("owner@example.com", "hash", "Owner", null);
        RestaurantProfile restaurant = new RestaurantProfile(owner, "Rest", "Addr", BigDecimal.TEN, BigDecimal.TEN);
        ReflectionTestUtils.setField(restaurant, "id", UUID.randomUUID());

        User customerUser = new User("cust@example.com", "hash", "Cust", null);
        CustomerProfile customer = new CustomerProfile(customerUser);
        ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());

        order = new Order(customer, restaurant, "INR", new BigDecimal("300.00"),
                "Home", null, null, "k1", "0".repeat(64));
        ReflectionTestUtils.setField(order, "id", orderId);
        order.markPaymentPaid();
        order.transitionTo(OrderStatus.READY);
        order.assignRider(rider);
    }

    @Test
    void pickedUpKeepsActiveCapacityAndRecordsRiderAudit() {
        when(riderProfileRepository.findIdByUserId(riderUserId)).thenReturn(Optional.of(riderId));
        when(userRepository.findById(riderUserId)).thenReturn(Optional.of(riderUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.findWithDetailsById(orderId)).thenReturn(Optional.of(order));

        OrderResponse res = service.updateStatusByRider(riderUserId, orderId, OrderStatus.PICKED_UP);

        assertThat(res.status()).isEqualTo(OrderStatus.PICKED_UP);
        assertThat(rider.getActiveCapacity()).isEqualTo(1);
        verify(riderProfileRepository, never()).findByIdForUpdate(any());

        ArgumentCaptor<OrderStatusHistory> cap = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(statusHistoryRepository).saveAndFlush(cap.capture());
        assertThat(cap.getValue().getChangedByRole()).isEqualTo(RoleName.RIDER);
        assertThat(cap.getValue().getFromStatus()).isEqualTo(OrderStatus.READY);
        assertThat(cap.getValue().getToStatus()).isEqualTo(OrderStatus.PICKED_UP);
    }

    @Test
    void deliveredDecrementsActiveCapacityAtomically() {
        order.transitionTo(OrderStatus.PICKED_UP);
        when(riderProfileRepository.findIdByUserId(riderUserId)).thenReturn(Optional.of(riderId));
        when(userRepository.findById(riderUserId)).thenReturn(Optional.of(riderUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(riderProfileRepository.findByIdForUpdate(riderId)).thenReturn(Optional.of(rider));
        when(orderRepository.findWithDetailsById(orderId)).thenReturn(Optional.of(order));

        OrderResponse res = service.updateStatusByRider(riderUserId, orderId, OrderStatus.DELIVERED);

        assertThat(res.status()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(rider.getActiveCapacity()).isZero();
        assertThat(rider.getReservedCapacity()).isZero();
    }

    @Test
    void unassignedRiderIsRejectedWith403() {
        UUID otherUserId = UUID.randomUUID();
        User otherUser = new User("other@example.com", "hash", "Other", null);
        ReflectionTestUtils.setField(otherUser, "id", otherUserId);
        RiderProfile otherRider = new RiderProfile(otherUser, VehicleType.BIKE, 2);
        ReflectionTestUtils.setField(otherRider, "id", UUID.randomUUID());

        when(riderProfileRepository.findIdByUserId(otherUserId)).thenReturn(Optional.of(otherRider.getId()));
        when(userRepository.findById(otherUserId)).thenReturn(Optional.of(otherUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.updateStatusByRider(otherUserId, orderId, OrderStatus.PICKED_UP))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void rejectsDuplicateOrSkippedRiderTransitionsWith409() {
        when(riderProfileRepository.findIdByUserId(riderUserId)).thenReturn(Optional.of(riderId));
        when(userRepository.findById(riderUserId)).thenReturn(Optional.of(riderUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        // READY -> DELIVERED (skip)
        assertInvalid(OrderStatus.DELIVERED);
        // READY -> READY (restaurant state)
        assertInvalid(OrderStatus.READY);

        order.transitionTo(OrderStatus.PICKED_UP);
        // PICKED_UP -> PICKED_UP (duplicate same-state)
        assertInvalid(OrderStatus.PICKED_UP);

        order.transitionTo(OrderStatus.DELIVERED);
        // DELIVERED -> DELIVERED (duplicate same-state)
        assertInvalid(OrderStatus.DELIVERED);
    }

    private void assertInvalid(OrderStatus target) {
        assertThatThrownBy(() -> service.updateStatusByRider(riderUserId, orderId, target))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(a.getCode()).isEqualTo("INVALID_ORDER_STATUS_TRANSITION");
                });
    }

    @Test
    void listRiderOrdersReturnsAssignedOrdersAndBlocksOtherRiders() {
        AuthenticatedUser riderPrincipal = new AuthenticatedUser(
                riderUserId, "rider@example.com", "Rider", UserStatus.ACTIVE, true,
                Set.of(RoleName.RIDER), null, null, riderId
        );
        when(riderProfileRepository.existsById(riderId)).thenReturn(true);
        when(orderRepository.findRiderOrderIds(riderId, OrderStatus.READY, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(orderId), PageRequest.of(0, 20), 1));
        when(orderRepository.findRiderOrdersWithDetailsByIds(List.of(orderId))).thenReturn(List.of(order));

        PageResponse<RiderOrderResponse> page = service.listRiderOrders(riderPrincipal, riderId, OrderStatus.READY, 0, 20);

        assertThat(page.totalElements()).isEqualTo(1);
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().get(0).id()).isEqualTo(orderId);
        assertThat(page.content().get(0).restaurantName()).isEqualTo("Rest");
        assertThat(page.content().get(0).restaurantAddress()).isEqualTo("Addr");
        assertThat(page.content().get(0).deliveryAddress()).isEqualTo("Home");

        UUID otherRiderId = UUID.randomUUID();
        assertThatThrownBy(() -> service.listRiderOrders(riderPrincipal, otherRiderId, null, 0, 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
