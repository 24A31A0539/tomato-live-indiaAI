package com.tomatolive.dispatch.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.dispatch.domain.DeliveryOffer;
import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.DispatchJobState;
import com.tomatolive.dispatch.repository.DeliveryOfferRepository;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.dispatch.repository.OutboxEventRepository;
import com.tomatolive.dispatch.service.DispatchTransactionalService.BatchOutcome;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.domain.VehicleType;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.rider.api.dto.OfferActionResponse;
import com.tomatolive.rider.service.RiderGeoStore.NearbyRiderCandidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DispatchServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private RiderProfileRepository riderProfileRepository;
    @Mock private UserRoleRepository userRoleRepository;
    @Mock private DispatchJobRepository dispatchJobRepository;
    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private DeliveryOfferRepository deliveryOfferRepository;
    @Mock private TransactionTemplate transactionTemplate;
    @Mock private TransactionStatus transactionStatus;

    private DispatchTransactionalService service;
    private UUID orderId;
    private Order order;
    private DispatchJob job;

    @BeforeEach
    void setUp() {
        DispatchProperties props = new DispatchProperties(
                true, true, true, 3, 5.0, 25, 30L, 60L, 5L, 2,
                "stream:dispatch:orders", "dispatch-workers"
        );
        service = new DispatchTransactionalService(
                orderRepository, riderProfileRepository, userRoleRepository,
                dispatchJobRepository, outboxEventRepository, deliveryOfferRepository,
                props, transactionTemplate
        );

        orderId = UUID.randomUUID();
        User owner = new User("owner@example.com", "hash", "Owner", null);
        RestaurantProfile restaurant = new RestaurantProfile(
                owner, "Rest", "Addr", new BigDecimal("17.385000"), new BigDecimal("78.486700")
        );
        User custUser = new User("cust@example.com", "hash", "Cust", null);
        CustomerProfile customer = new CustomerProfile(custUser);
        order = new Order(customer, restaurant, "INR", new BigDecimal("200.00"),
                "Home", null, null, "k1", "0".repeat(64));
        ReflectionTestUtils.setField(order, "id", orderId);
        order.markPaymentPaid();
        order.transitionTo(OrderStatus.READY);
        order.markDispatchSearching();

        job = new DispatchJob(order, Instant.now());

        lenient().when(transactionTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(transactionStatus);
        });
    }

    @Test
    void createsAdaptivePartialBatchAndMarksJobOffered() {
        RiderProfile r1 = freshRider("r1@example.com", 2);
        RiderProfile r2 = freshRider("r2@example.com", 1);

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.of(job));
        when(deliveryOfferRepository.countByOrderIdAndStatus(orderId, DeliveryOfferStatus.PENDING)).thenReturn(0L);
        when(deliveryOfferRepository.findOfferedRiderIds(orderId)).thenReturn(List.of());
        when(riderProfileRepository.findEligibleRiderIds(anyCollection(), any(Instant.class)))
                .thenReturn(List.of(r1.getId(), r2.getId()));
        when(riderProfileRepository.findEligibleByIdsForUpdateSorted(anyCollection(), any(Instant.class)))
                .thenReturn(List.of(r1, r2));

        BatchOutcome outcome = service.createOfferBatchForGeneration(orderId, 1L, List.of(
                new NearbyRiderCandidate(r1.getId(), 300),
                new NearbyRiderCandidate(r2.getId(), 500)
        ));

        assertThat(outcome).isEqualTo(BatchOutcome.OFFERS_CREATED);
        assertThat(job.getState()).isEqualTo(DispatchJobState.OFFERED);
        assertThat(job.getOfferRound()).isEqualTo(1);
        assertThat(order.getDispatchStatus()).isEqualTo(DispatchStatus.OFFERED);
        assertThat(r1.getReservedCapacity()).isEqualTo(1);
        assertThat(r2.getReservedCapacity()).isEqualTo(1);
        verify(deliveryOfferRepository, times(2)).save(any(DeliveryOffer.class));
    }

    @Test
    void skipsStaleGenerationAndDuplicateOfferedBatch() {
        job.scheduleRetry(Instant.now(), "RETRY", 10, Instant.now()); // generation=2
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.of(job));

        BatchOutcome stale = service.createOfferBatchForGeneration(orderId, 1L, List.of());
        assertThat(stale).isEqualTo(BatchOutcome.SKIP_STALE_GENERATION);

        job.markOffered(Instant.now());
        when(deliveryOfferRepository.countByOrderIdAndStatus(orderId, DeliveryOfferStatus.PENDING)).thenReturn(2L);
        BatchOutcome dup = service.createOfferBatchForGeneration(orderId, 2L, List.of());
        assertThat(dup).isEqualTo(BatchOutcome.SKIP_ALREADY_OFFERED);
        verify(deliveryOfferRepository, never()).save(any());
    }

    @Test
    void noEligibleRidersSchedulesDurableRetryAndFlagsNeedsAttention() {
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.of(job));
        when(deliveryOfferRepository.countByOrderIdAndStatus(orderId, DeliveryOfferStatus.PENDING)).thenReturn(0L);
        when(deliveryOfferRepository.findOfferedRiderIds(orderId)).thenReturn(List.of());

        BatchOutcome first = service.createOfferBatchForGeneration(orderId, 1L, List.of());
        assertThat(first).isEqualTo(BatchOutcome.NO_RIDERS_RETRY_SCHEDULED);
        assertThat(job.getGeneration()).isEqualTo(2L);
        assertThat(job.getRetryCount()).isEqualTo(1);
        assertThat(job.isNeedsAttention()).isFalse();
        // Backoff is 2s + controlled jitter [0, 1000ms]
        assertThat(job.getNextRetryAt())
                .isAfterOrEqualTo(Instant.now().plusMillis(1500))
                .isBeforeOrEqualTo(Instant.now().plusMillis(3500));

        BatchOutcome second = service.createOfferBatchForGeneration(orderId, 2L, List.of());
        assertThat(second).isEqualTo(BatchOutcome.NO_RIDERS_RETRY_SCHEDULED);
        assertThat(job.getGeneration()).isEqualTo(3L);
        assertThat(job.getRetryCount()).isEqualTo(2);
        assertThat(job.isNeedsAttention()).isTrue();

        ArgumentCaptor<Long> genCap = ArgumentCaptor.forClass(Long.class);
        verify(outboxEventRepository, times(2)).insertIfAbsent(
                anyString(), anyString(), eq(orderId), genCap.capture(), anyString(), any(Instant.class)
        );
        assertThat(genCap.getAllValues()).containsExactly(2L, 3L);
    }

    @Test
    void acceptOfferCancelsCompetingOffersAndTransitionsCapacitiesAtomically() {
        RiderProfile winner = freshRider("winner@example.com", 2);
        RiderProfile loser = freshRider("loser@example.com", 2);
        winner.reserveCapacity();
        loser.reserveCapacity();

        DeliveryOffer winningOffer = new DeliveryOffer(order, winner, 1, 200, Instant.now().plusSeconds(30));
        UUID winOfferId = UUID.randomUUID();
        ReflectionTestUtils.setField(winningOffer, "id", winOfferId);

        DeliveryOffer losingOffer = new DeliveryOffer(order, loser, 1, 350, Instant.now().plusSeconds(30));
        UUID loseOfferId = UUID.randomUUID();
        ReflectionTestUtils.setField(losingOffer, "id", loseOfferId);

        AuthenticatedUser caller = new AuthenticatedUser(
                winner.getUser().getId(), "winner@example.com", "Winner",
                UserStatus.ACTIVE, true, Set.of(RoleName.RIDER), null, null, winner.getId()
        );

        when(deliveryOfferRepository.findIdsByOfferId(winOfferId))
                .thenReturn(Optional.of(projection(winOfferId, orderId, winner.getId())));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(deliveryOfferRepository.findPendingRiderIdsByOrderId(orderId))
                .thenReturn(List.of(winner.getId(), loser.getId()));
        when(riderProfileRepository.findByIdsForUpdateSorted(anyCollection()))
                .thenReturn(List.of(winner, loser));
        when(deliveryOfferRepository.findPendingByOrderIdForUpdate(orderId))
                .thenReturn(List.of(winningOffer, losingOffer));
        when(userRoleRepository.existsByUserIdAndRoleAndActiveTrue(winner.getUser().getId(), RoleName.RIDER))
                .thenReturn(true);
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.of(job));

        OfferActionResponse res = service.acceptOffer(caller, winner.getId(), winOfferId);

        assertThat(res.status()).isEqualTo(DeliveryOfferStatus.ACCEPTED);
        assertThat(winningOffer.getStatus()).isEqualTo(DeliveryOfferStatus.ACCEPTED);
        assertThat(losingOffer.getStatus()).isEqualTo(DeliveryOfferStatus.CANCELLED);
        assertThat(winner.getReservedCapacity()).isZero();
        assertThat(winner.getActiveCapacity()).isEqualTo(1);
        assertThat(loser.getReservedCapacity()).isZero();
        assertThat(loser.getActiveCapacity()).isZero();
        assertThat(order.getRider()).isEqualTo(winner);
        assertThat(order.getDispatchStatus()).isEqualTo(DispatchStatus.ASSIGNED);
        assertThat(job.getState()).isEqualTo(DispatchJobState.ASSIGNED);
    }

    @Test
    void lastRejectedOfferReleasesCapacityAndSchedulesNextGenerationRetry() {
        RiderProfile rider = freshRider("only@example.com", 2);
        rider.reserveCapacity();

        DeliveryOffer offer = new DeliveryOffer(order, rider, 1, 250, Instant.now().plusSeconds(30));
        UUID offerId = UUID.randomUUID();
        ReflectionTestUtils.setField(offer, "id", offerId);
        job.markOffered(Instant.now());
        order.markDispatchOffered();

        AuthenticatedUser caller = new AuthenticatedUser(
                rider.getUser().getId(), "only@example.com", "Only",
                UserStatus.ACTIVE, true, Set.of(RoleName.RIDER), null, null, rider.getId()
        );

        when(deliveryOfferRepository.findIdsByOfferId(offerId))
                .thenReturn(Optional.of(projection(offerId, orderId, rider.getId())));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(riderProfileRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));
        when(deliveryOfferRepository.findPendingByOrderIdForUpdate(orderId)).thenReturn(List.of(offer));
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.of(job));

        OfferActionResponse res = service.rejectOffer(caller, rider.getId(), offerId);

        assertThat(res.status()).isEqualTo(DeliveryOfferStatus.REJECTED);
        assertThat(rider.getReservedCapacity()).isZero();
        assertThat(order.getDispatchStatus()).isEqualTo(DispatchStatus.SEARCHING);
        assertThat(job.getState()).isEqualTo(DispatchJobState.SEARCHING);
        assertThat(job.getGeneration()).isEqualTo(2L);
        verify(outboxEventRepository).insertIfAbsent(
                anyString(), anyString(), eq(orderId), eq(2L), anyString(), any(Instant.class)
        );
    }

    @Test
    void expiredOfferAcceptanceReleasesCapacityAndThrows409() {
        RiderProfile rider = freshRider("late@example.com", 2);
        rider.reserveCapacity();

        DeliveryOffer expiredOffer = new DeliveryOffer(order, rider, 1, 100, Instant.now().minusSeconds(2));
        UUID offerId = UUID.randomUUID();
        ReflectionTestUtils.setField(expiredOffer, "id", offerId);

        AuthenticatedUser caller = new AuthenticatedUser(
                rider.getUser().getId(), "late@example.com", "Late",
                UserStatus.ACTIVE, true, Set.of(RoleName.RIDER), null, null, rider.getId()
        );

        when(deliveryOfferRepository.findIdsByOfferId(offerId))
                .thenReturn(Optional.of(projection(offerId, orderId, rider.getId())));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(deliveryOfferRepository.findPendingRiderIdsByOrderId(orderId)).thenReturn(List.of(rider.getId()));
        when(riderProfileRepository.findByIdsForUpdateSorted(anyCollection())).thenReturn(List.of(rider));
        when(riderProfileRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));
        when(deliveryOfferRepository.findPendingByOrderIdForUpdate(orderId)).thenReturn(List.of(expiredOffer));
        when(dispatchJobRepository.findByOrderId(orderId)).thenReturn(Optional.of(job));

        assertThatThrownBy(() -> service.acceptOffer(caller, rider.getId(), offerId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(a.getCode()).isEqualTo("OFFER_EXPIRED");
                });

        assertThat(expiredOffer.getStatus()).isEqualTo(DeliveryOfferStatus.EXPIRED);
        assertThat(rider.getReservedCapacity()).isZero();
    }

    @Test
    void backoffScheduleIsCappedAt15Seconds() {
        assertThat(DispatchTransactionalService.computeRetryBackoffSeconds(1)).isEqualTo(2L);
        assertThat(DispatchTransactionalService.computeRetryBackoffSeconds(5)).isEqualTo(2L);
        assertThat(DispatchTransactionalService.computeRetryBackoffSeconds(6)).isEqualTo(5L);
        assertThat(DispatchTransactionalService.computeRetryBackoffSeconds(10)).isEqualTo(5L);
        assertThat(DispatchTransactionalService.computeRetryBackoffSeconds(11)).isEqualTo(10L);
        assertThat(DispatchTransactionalService.computeRetryBackoffSeconds(12)).isEqualTo(15L);
        assertThat(DispatchTransactionalService.computeRetryBackoffSeconds(100)).isEqualTo(15L);
    }

    private RiderProfile freshRider(String email, int maxCapacity) {
        User user = new User(email, "hash", "Rider", null);
        user.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        RiderProfile rider = new RiderProfile(user, VehicleType.BIKE, maxCapacity);
        ReflectionTestUtils.setField(rider, "id", UUID.randomUUID());
        rider.updateFreshLocation(new BigDecimal("17.385000"), new BigDecimal("78.486700"), Instant.now(), true);
        return rider;
    }

    private DeliveryOfferRepository.ExpiredOfferProjection projection(UUID offerId, UUID orderId, UUID riderId) {
        return new DeliveryOfferRepository.ExpiredOfferProjection() {
            @Override public UUID getOfferId() { return offerId; }
            @Override public UUID getOrderId() { return orderId; }
            @Override public UUID getRiderId() { return riderId; }
        };
    }
}
