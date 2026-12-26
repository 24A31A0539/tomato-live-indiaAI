package com.tomatolive.order.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.OutboxEvent;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.dispatch.repository.OutboxEventRepository;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.order.api.dto.OrderResponse;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.OrderStatusHistory;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderStatusHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderStatusServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderStatusHistoryRepository statusHistoryRepository;
    @Mock private RestaurantProfileRepository restaurantProfileRepository;
    @Mock private RiderProfileRepository riderProfileRepository;
    @Mock private UserRepository userRepository;
    @Mock private DispatchJobRepository dispatchJobRepository;
    @Mock private OutboxEventRepository outboxEventRepository;

    private OrderStatusService service;

    private UUID ownerId;
    private UUID restaurantId;
    private UUID orderId;
    private User owner;
    private RestaurantProfile restaurant;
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
        ownerId = UUID.randomUUID();
        restaurantId = UUID.randomUUID();
        orderId = UUID.randomUUID();

        owner = new User("owner@example.com", "hash", "Owner", null);
        owner.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(owner, "id", ownerId);

        restaurant = new RestaurantProfile(owner, "Spice Hub", "10 Main St", BigDecimal.TEN, BigDecimal.TEN);
        ReflectionTestUtils.setField(restaurant, "id", restaurantId);

        User customerUser = new User("cust@example.com", "hash", "Cust", null);
        CustomerProfile customer = new CustomerProfile(customerUser);
        ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());

        order = new Order(customer, restaurant, "INR", new BigDecimal("250.00"),
                "Home", null, null, "k1", "0".repeat(64));
        ReflectionTestUtils.setField(order, "id", orderId);
    }

    @Test
    void acceptsPaidOrderAndRecordsImmutableAuditRowWithoutChangingPaymentStatus() {
        order.markPaymentPaid();
        when(restaurantProfileRepository.findByUserId(ownerId)).thenReturn(Optional.of(restaurant));
        when(userRepository.findById(ownerId)).thenReturn(Optional.of(owner));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.findWithDetailsById(orderId)).thenReturn(Optional.of(order));

        OrderResponse res = service.updateStatusByRestaurant(ownerId, orderId, OrderStatus.ACCEPTED);

        assertThat(res.status()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(res.paymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(res.dispatchStatus()).isEqualTo(DispatchStatus.IDLE);

        ArgumentCaptor<OrderStatusHistory> cap = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(statusHistoryRepository).saveAndFlush(cap.capture());
        assertThat(cap.getValue().getFromStatus()).isEqualTo(OrderStatus.PLACED);
        assertThat(cap.getValue().getToStatus()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(cap.getValue().getChangedByRole()).isEqualTo(RoleName.RESTAURANT);
    }

    @Test
    void marksAcceptedOrderReadyAndCreatesDispatchJobAndOutboxEvent() {
        order.markPaymentPaid();
        order.transitionTo(OrderStatus.ACCEPTED);
        when(restaurantProfileRepository.findByUserId(ownerId)).thenReturn(Optional.of(restaurant));
        when(userRepository.findById(ownerId)).thenReturn(Optional.of(owner));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.empty());
        when(orderRepository.findWithDetailsById(orderId)).thenReturn(Optional.of(order));

        OrderResponse res = service.updateStatusByRestaurant(ownerId, orderId, OrderStatus.READY);

        assertThat(res.status()).isEqualTo(OrderStatus.READY);
        assertThat(res.paymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(res.dispatchStatus()).isEqualTo(DispatchStatus.SEARCHING);

        ArgumentCaptor<DispatchJob> jobCap = ArgumentCaptor.forClass(DispatchJob.class);
        verify(dispatchJobRepository).saveAndFlush(jobCap.capture());
        assertThat(jobCap.getValue().getGeneration()).isEqualTo(1L);

        ArgumentCaptor<OutboxEvent> outboxCap = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).saveAndFlush(outboxCap.capture());
        assertThat(outboxCap.getValue().getEventType()).isEqualTo(OutboxEvent.EVENT_ORDER_READY);
        assertThat(outboxCap.getValue().getEventGeneration()).isEqualTo(1L);
    }

    @Test
    void rejectsAcceptingPendingOrFailedPaymentOrder() {
        when(restaurantProfileRepository.findByUserId(ownerId)).thenReturn(Optional.of(restaurant));
        when(userRepository.findById(ownerId)).thenReturn(Optional.of(owner));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.updateStatusByRestaurant(ownerId, orderId, OrderStatus.ACCEPTED))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(a.getCode()).isEqualTo("ORDER_NOT_PAID");
                });

        order.markPaymentFailed();
        assertThatThrownBy(() -> service.updateStatusByRestaurant(ownerId, orderId, OrderStatus.ACCEPTED))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("ORDER_NOT_PAID"));
        verify(statusHistoryRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsInvalidAndSameStateTransitionsWith409() {
        order.markPaymentPaid();
        when(restaurantProfileRepository.findByUserId(ownerId)).thenReturn(Optional.of(restaurant));
        when(userRepository.findById(ownerId)).thenReturn(Optional.of(owner));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        // PLACED -> READY (skip)
        assertInvalidTransition(OrderStatus.READY);
        // PLACED -> PICKED_UP (rider-only)
        assertInvalidTransition(OrderStatus.PICKED_UP);

        order.transitionTo(OrderStatus.ACCEPTED);
        // ACCEPTED -> ACCEPTED (duplicate same-state)
        assertInvalidTransition(OrderStatus.ACCEPTED);
        // ACCEPTED -> PLACED (backward)
        assertInvalidTransition(OrderStatus.PLACED);

        order.transitionTo(OrderStatus.READY);
        // READY -> READY (duplicate same-state)
        assertInvalidTransition(OrderStatus.READY);
        // READY -> PICKED_UP (rider-only)
        assertInvalidTransition(OrderStatus.PICKED_UP);
    }

    @Test
    void rejectsCrossRestaurantAccess() {
        UUID otherOwnerId = UUID.randomUUID();
        User otherOwner = new User("other@example.com", "hash", "Other", null);
        ReflectionTestUtils.setField(otherOwner, "id", otherOwnerId);
        RestaurantProfile otherRest = new RestaurantProfile(otherOwner, "Other", "Addr", BigDecimal.ONE, BigDecimal.ONE);
        ReflectionTestUtils.setField(otherRest, "id", UUID.randomUUID());

        when(restaurantProfileRepository.findByUserId(otherOwnerId)).thenReturn(Optional.of(otherRest));
        when(userRepository.findById(otherOwnerId)).thenReturn(Optional.of(otherOwner));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.updateStatusByRestaurant(otherOwnerId, orderId, OrderStatus.ACCEPTED))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        when(orderRepository.findWithDetailsById(orderId)).thenReturn(Optional.of(order));
        assertThatThrownBy(() -> service.getRestaurantOrder(otherOwnerId, orderId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    private void assertInvalidTransition(OrderStatus target) {
        assertThatThrownBy(() -> service.updateStatusByRestaurant(ownerId, orderId, target))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(a.getCode()).isEqualTo("INVALID_ORDER_STATUS_TRANSITION");
                });
    }
}
