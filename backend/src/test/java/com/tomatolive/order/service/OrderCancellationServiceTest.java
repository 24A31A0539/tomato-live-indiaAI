package com.tomatolive.order.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.domain.DeliveryOffer;
import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.DispatchJobState;
import com.tomatolive.dispatch.repository.DeliveryOfferRepository;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.domain.VehicleType;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.api.dto.OrderCancellationResponse;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.OrderStatusHistory;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderStatusHistoryRepository;
import com.tomatolive.tracking.event.OrderStatusChangedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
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
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderCancellationServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderStatusHistoryRepository statusHistoryRepository;
    @Mock private CustomerProfileRepository customerProfileRepository;
    @Mock private RestaurantProfileRepository restaurantProfileRepository;
    @Mock private RiderProfileRepository riderProfileRepository;
    @Mock private UserRepository userRepository;
    @Mock private DispatchJobRepository dispatchJobRepository;
    @Mock private DeliveryOfferRepository deliveryOfferRepository;
    @Mock private ApplicationEventPublisher eventPublisher;

    private OrderCancellationService service;

    private UUID customerUserId;
    private UUID restaurantUserId;
    private UUID orderId;
    private User customerUser;
    private User restaurantUser;
    private CustomerProfile customerProfile;
    private RestaurantProfile restaurantProfile;
    private Order order;

    @BeforeEach
    void setUp() {
        service = new OrderCancellationService(
                orderRepository, statusHistoryRepository, customerProfileRepository,
                restaurantProfileRepository, riderProfileRepository, userRepository,
                dispatchJobRepository, deliveryOfferRepository
        );
        service.setEventPublisher(eventPublisher);

        customerUserId = UUID.randomUUID();
        restaurantUserId = UUID.randomUUID();
        orderId = UUID.randomUUID();

        customerUser = new User("cust@example.com", "hash", "Customer", null);
        customerUser.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(customerUser, "id", customerUserId);

        restaurantUser = new User("owner@example.com", "hash", "Owner", null);
        restaurantUser.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(restaurantUser, "id", restaurantUserId);

        customerProfile = new CustomerProfile(customerUser, "12 Main St", null, null);
        ReflectionTestUtils.setField(customerProfile, "id", UUID.randomUUID());

        restaurantProfile = new RestaurantProfile(restaurantUser, "Spice Hub", "Tasty", "9876543210", "42 Food St",
                new BigDecimal("17.385000"), new BigDecimal("78.486700"));
        ReflectionTestUtils.setField(restaurantProfile, "id", UUID.randomUUID());

        order = new Order(customerProfile, restaurantProfile, "INR", new BigDecimal("350.00"),
                "12 Main St", null, null, "key-1", "a".repeat(64));
        ReflectionTestUtils.setField(order, "id", orderId);
    }

    @Test
    void customerCanCancelPlacedUnpaidOrder() {
        AuthenticatedUser caller = authUser(customerUserId, "cust@example.com", RoleName.CUSTOMER);
        when(userRepository.findById(customerUserId)).thenReturn(Optional.of(customerUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(customerProfileRepository.findByUserId(customerUserId)).thenReturn(Optional.of(customerProfile));
        when(deliveryOfferRepository.findActiveRiderIdsByOrderId(orderId)).thenReturn(List.of());
        when(deliveryOfferRepository.findActiveByOrderIdForUpdate(orderId)).thenReturn(List.of());
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.empty());

        OrderCancellationResponse resp = service.cancelOrder(caller, orderId, "Changed my mind");

        assertThat(resp.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(resp.dispatchStatus()).isEqualTo(DispatchStatus.CANCELLED);
        assertThat(resp.paymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(resp.total()).isEqualByComparingTo("350.00");
        assertThat(resp.totalAmount()).isEqualByComparingTo("350.00");
        assertThat(resp.refundStatus()).isEqualTo(OrderCancellationResponse.REFUND_NOT_REQUIRED);
        assertThat(resp.cancelledByRole()).isEqualTo(RoleName.CUSTOMER);
        assertThat(resp.cancellationReason()).isEqualTo("Changed my mind");

        ArgumentCaptor<OrderStatusHistory> historyCaptor = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(statusHistoryRepository).saveAndFlush(historyCaptor.capture());
        assertThat(historyCaptor.getValue().getFromStatus()).isEqualTo(OrderStatus.PLACED);
        assertThat(historyCaptor.getValue().getToStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(historyCaptor.getValue().getChangedByRole()).isEqualTo(RoleName.CUSTOMER);
        verify(eventPublisher).publishEvent(any(OrderStatusChangedEvent.class));
    }

    @Test
    void paidOrderCancellationNeverFakesRefund() {
        order.markPaymentPaid();
        order.transitionTo(OrderStatus.ACCEPTED);

        AuthenticatedUser caller = authUser(customerUserId, "cust@example.com", RoleName.CUSTOMER);
        when(userRepository.findById(customerUserId)).thenReturn(Optional.of(customerUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(customerProfileRepository.findByUserId(customerUserId)).thenReturn(Optional.of(customerProfile));
        when(deliveryOfferRepository.findActiveRiderIdsByOrderId(orderId)).thenReturn(List.of());
        when(deliveryOfferRepository.findActiveByOrderIdForUpdate(orderId)).thenReturn(List.of());
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.empty());

        OrderCancellationResponse resp = service.cancelOrder(caller, orderId, null);

        assertThat(resp.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(resp.paymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(resp.refundStatus()).isEqualTo(OrderCancellationResponse.REFUND_MANUAL_REVIEW);
        assertThat(resp.refundNote()).contains("No automated refund");
    }

    @Test
    void customerCannotCancelReadyOrder() {
        order.transitionTo(OrderStatus.READY);
        AuthenticatedUser caller = authUser(customerUserId, "cust@example.com", RoleName.CUSTOMER);
        when(userRepository.findById(customerUserId)).thenReturn(Optional.of(customerUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(customerProfileRepository.findByUserId(customerUserId)).thenReturn(Optional.of(customerProfile));

        assertThatThrownBy(() -> service.cancelOrder(caller, orderId, "too late"))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("ORDER_CANNOT_BE_CANCELLED");
        verify(orderRepository, never()).saveAndFlush(any());
    }

    @Test
    void restaurantCancellingReadyOrderReleasesOffersAssignedRiderAndFencesDispatchJob() {
        User r1User = new User("r1@example.com", "hash", "R1", null);
        User r2User = new User("r2@example.com", "hash", "R2", null);
        RiderProfile pendingRider = new RiderProfile(r1User, VehicleType.BIKE, "TS09AA1111", "DL1", 2);
        RiderProfile assignedRider = new RiderProfile(r2User, VehicleType.BIKE, "TS09AA2222", "DL2", 2);
        ReflectionTestUtils.setField(pendingRider, "id", UUID.fromString("00000000-0000-0000-0000-000000000001"));
        ReflectionTestUtils.setField(assignedRider, "id", UUID.fromString("00000000-0000-0000-0000-000000000002"));
        pendingRider.reserveCapacity();
        assignedRider.reserveCapacity();
        assignedRider.promoteReservedToActive();

        order.transitionTo(OrderStatus.READY);
        order.assignRider(assignedRider);

        DeliveryOffer pendingOffer = new DeliveryOffer(order, pendingRider, 1, 500, Instant.now().plusSeconds(30));
        DeliveryOffer acceptedOffer = new DeliveryOffer(order, assignedRider, 1, 400, Instant.now().plusSeconds(30));
        acceptedOffer.accept(Instant.now());

        DispatchJob job = new DispatchJob(order, Instant.now());
        long genBefore = job.getGeneration();

        AuthenticatedUser caller = authUser(restaurantUserId, "owner@example.com", RoleName.RESTAURANT);
        when(userRepository.findById(restaurantUserId)).thenReturn(Optional.of(restaurantUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(restaurantProfileRepository.findByUserId(restaurantUserId)).thenReturn(Optional.of(restaurantProfile));
        when(deliveryOfferRepository.findActiveRiderIdsByOrderId(orderId))
                .thenReturn(List.of(pendingRider.getId(), assignedRider.getId()));
        when(riderProfileRepository.findByIdsForUpdateSorted(any()))
                .thenReturn(List.of(pendingRider, assignedRider));
        when(deliveryOfferRepository.findActiveByOrderIdForUpdate(orderId))
                .thenReturn(List.of(pendingOffer, acceptedOffer));
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.of(job));

        OrderCancellationResponse resp = service.cancelOrder(caller, orderId, "Out of ingredients");

        assertThat(resp.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(resp.releasedPendingOffers()).isEqualTo(1);
        assertThat(resp.releasedAssignedRider()).isTrue();
        assertThat(pendingOffer.getStatus()).isEqualTo(DeliveryOfferStatus.CANCELLED);
        assertThat(acceptedOffer.getStatus()).isEqualTo(DeliveryOfferStatus.CANCELLED);
        assertThat(pendingRider.getReservedCapacity()).isZero();
        assertThat(assignedRider.getActiveCapacity()).isZero();
        assertThat(order.getRider()).isNull();
        assertThat(job.getState()).isEqualTo(DispatchJobState.CANCELLED);
        assertThat(job.getGeneration()).isGreaterThan(genBefore);

        // Verify strict lock order: orders -> rider_profiles -> delivery_offers
        InOrder io = inOrder(orderRepository, riderProfileRepository, deliveryOfferRepository);
        io.verify(orderRepository).findByIdForUpdate(orderId);
        io.verify(riderProfileRepository).findByIdsForUpdateSorted(any());
        io.verify(deliveryOfferRepository).findActiveByOrderIdForUpdate(orderId);
    }

    @Test
    void rejectsCancellationAfterPickupDeliveryOrRepeat() {
        AuthenticatedUser caller = authUser(restaurantUserId, "owner@example.com", RoleName.RESTAURANT);
        when(userRepository.findById(restaurantUserId)).thenReturn(Optional.of(restaurantUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(restaurantProfileRepository.findByUserId(restaurantUserId)).thenReturn(Optional.of(restaurantProfile));

        order.transitionTo(OrderStatus.PICKED_UP);
        assertThatThrownBy(() -> service.cancelOrder(caller, orderId, "no"))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("ORDER_CANNOT_BE_CANCELLED");

        order.transitionTo(OrderStatus.DELIVERED);
        assertThatThrownBy(() -> service.cancelOrder(caller, orderId, "no"))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("ORDER_CANNOT_BE_CANCELLED");

        order.cancel(restaurantUser, RoleName.RESTAURANT, "already", Instant.now());
        assertThatThrownBy(() -> service.cancelOrder(caller, orderId, "again"))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_ORDER_STATUS_TRANSITION");
    }

    @Test
    void riderCannotCancelOrderAndWrongOwnerForbidden() {
        AuthenticatedUser rider = authUser(UUID.randomUUID(), "r@example.com", RoleName.RIDER);
        assertThatThrownBy(() -> service.cancelOrder(rider, orderId, null))
                .isInstanceOf(ApiException.class)
                .extracting("status").isEqualTo(HttpStatus.FORBIDDEN);

        UUID otherUserId = UUID.randomUUID();
        User otherUser = new User("other@example.com", "hash", "Other", null);
        ReflectionTestUtils.setField(otherUser, "id", otherUserId);
        CustomerProfile otherCustomer = new CustomerProfile(otherUser, "Other St", null, null);
        ReflectionTestUtils.setField(otherCustomer, "id", UUID.randomUUID());

        AuthenticatedUser otherCaller = authUser(otherUserId, "other@example.com", RoleName.CUSTOMER);
        when(userRepository.findById(otherUserId)).thenReturn(Optional.of(otherUser));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(customerProfileRepository.findByUserId(otherUserId)).thenReturn(Optional.of(otherCustomer));

        assertThatThrownBy(() -> service.cancelOrder(otherCaller, orderId, null))
                .isInstanceOf(ApiException.class)
                .extracting("status").isEqualTo(HttpStatus.FORBIDDEN);
    }

    private AuthenticatedUser authUser(UUID id, String email, RoleName role) {
        return new AuthenticatedUser(id, email, "Test " + role, UserStatus.ACTIVE, true,
                Set.of(role), null, null, null);
    }
}
