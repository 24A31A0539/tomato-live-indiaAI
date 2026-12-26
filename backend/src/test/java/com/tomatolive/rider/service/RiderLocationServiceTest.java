package com.tomatolive.rider.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.domain.VehicleType;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.rider.api.dto.RiderLocationResponse;
import com.tomatolive.rider.api.dto.RiderProfileResponse;
import com.tomatolive.rider.api.dto.UpdateRiderLocationRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RiderLocationServiceTest {

    @Mock private RiderProfileRepository riderProfileRepository;
    @Mock private RiderGeoStore riderGeoStore;
    @Mock private TransactionTemplate transactionTemplate;
    @Mock private TransactionStatus transactionStatus;

    private RiderLocationService service;
    private UUID riderUserId;
    private UUID riderId;
    private AuthenticatedUser riderPrincipal;
    private RiderProfile riderProfile;

    @BeforeEach
    void setUp() {
        DispatchProperties props = new DispatchProperties(
                true, true, true, 3, 5.0, 25, 30L, 60L, 5L, 10,
                "stream:dispatch:orders", "dispatch-workers"
        );
        service = new RiderLocationService(riderProfileRepository, riderGeoStore, props, transactionTemplate);

        riderUserId = UUID.randomUUID();
        riderId = UUID.randomUUID();
        riderPrincipal = new AuthenticatedUser(
                riderUserId, "rider@example.com", "Rider", UserStatus.ACTIVE, true,
                Set.of(RoleName.RIDER), null, null, riderId
        );
        User user = new User("rider@example.com", "hash", "Rider", null);
        ReflectionTestUtils.setField(user, "id", riderUserId);
        riderProfile = new RiderProfile(user, VehicleType.BIKE, 2);
        ReflectionTestUtils.setField(riderProfile, "id", riderId);

        lenient().when(transactionTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(transactionStatus);
        });
    }

    @Test
    void rejectsFutureDatedTimestampWith400() {
        UpdateRiderLocationRequest req = new UpdateRiderLocationRequest(
                new BigDecimal("17.385000"),
                new BigDecimal("78.486700"),
                Instant.now().plusSeconds(30)
        );

        assertThatThrownBy(() -> service.updateLocation(riderPrincipal, riderId, req))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(a.getCode()).isEqualTo("INVALID_LOCATION_TIMESTAMP");
                });
        verifyNoInteractions(riderProfileRepository, riderGeoStore);
    }

    @Test
    void rejectsCrossRiderLocationUpdateWith403() {
        UUID otherRiderId = UUID.randomUUID();
        UpdateRiderLocationRequest req = new UpdateRiderLocationRequest(
                new BigDecimal("17.385000"), new BigDecimal("78.486700"), Instant.now()
        );

        assertThatThrownBy(() -> service.updateLocation(riderPrincipal, otherRiderId, req))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(riderProfileRepository, riderGeoStore);
    }

    @Test
    void equalTimestampRepairsRedisUsingAuthoritativePostgresCoordinates() {
        Instant existingTs = Instant.now().minusSeconds(10);
        riderProfile.updateFreshLocation(
                new BigDecimal("17.385000"), new BigDecimal("78.486700"), existingTs, true
        );

        when(riderProfileRepository.findById(riderId)).thenReturn(Optional.of(riderProfile));
        // Strict monotonic UPDATE returns 0 rows on equal timestamp
        when(riderProfileRepository.updateLocationIfNewer(
                eq(riderId), any(), any(), eq(existingTs), anyBoolean(), any()
        )).thenReturn(0);

        UpdateRiderLocationRequest req = new UpdateRiderLocationRequest(
                new BigDecimal("17.999999"), new BigDecimal("78.999999"), existingTs
        );

        RiderLocationResponse res = service.updateLocation(riderPrincipal, riderId, req);

        assertThat(res.accepted()).isFalse();
        assertThat(res.lat()).isEqualByComparingTo("17.385000");
        assertThat(res.lng()).isEqualByComparingTo("78.486700");

        ArgumentCaptor<Long> ttlCap = ArgumentCaptor.forClass(Long.class);
        verify(riderGeoStore).upsertLocationAtomic(
                eq(riderId),
                eq(new BigDecimal("17.385000")),
                eq(new BigDecimal("78.486700")),
                eq(existingTs.toEpochMilli()),
                ttlCap.capture()
        );
        // Remaining TTL should be ~50s (less than 60s, greater than 30s)
        assertThat(ttlCap.getValue()).isBetween(30_000L, 60_000L);
    }

    @Test
    void returns503WhenRedisSyncFailsAfterPostgresCommit() {
        Instant ts = Instant.now().minusSeconds(2);
        riderProfile.updateFreshLocation(new BigDecimal("17.385000"), new BigDecimal("78.486700"), ts, true);

        when(riderProfileRepository.findById(riderId)).thenReturn(Optional.of(riderProfile));
        when(riderProfileRepository.updateLocationIfNewer(
                eq(riderId), any(), any(), eq(ts), eq(true), any()
        )).thenReturn(1);
        when(riderGeoStore.upsertLocationAtomic(any(), any(), any(), anyLong(), anyLong()))
                .thenThrow(new RedisConnectionFailureException("Redis down"));

        UpdateRiderLocationRequest req = new UpdateRiderLocationRequest(
                new BigDecimal("17.385000"), new BigDecimal("78.486700"), ts
        );

        assertThatThrownBy(() -> service.updateLocation(riderPrincipal, riderId, req))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(a.getCode()).isEqualTo("REDIS_UNAVAILABLE");
                });
    }

    @Test
    void getProfileReturnsOwnerDataAndBlocksOtherRiders() {
        riderProfile.reserveCapacity();
        when(riderProfileRepository.findById(riderId)).thenReturn(Optional.of(riderProfile));

        RiderProfileResponse res = service.getProfile(riderPrincipal, riderId);
        assertThat(res.riderId()).isEqualTo(riderId);
        assertThat(res.maxCapacity()).isEqualTo(2);
        assertThat(res.reservedCapacity()).isEqualTo(1);
        assertThat(res.activeCapacity()).isZero();

        UUID otherRiderId = UUID.randomUUID();
        assertThatThrownBy(() -> service.getProfile(riderPrincipal, otherRiderId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void goOfflineMarksOfflineWithoutRemovingCapacityAndRemovesFromRedis() {
        riderProfile.updateFreshLocation(
                new BigDecimal("17.385000"), new BigDecimal("78.486700"), Instant.now(), true
        );
        riderProfile.reserveCapacity();
        riderProfile.promoteReservedToActive();

        RiderProfile offlineState = new RiderProfile(riderProfile.getUser(), VehicleType.BIKE, 2);
        ReflectionTestUtils.setField(offlineState, "id", riderId);
        offlineState.updateFreshLocation(
                new BigDecimal("17.385000"), new BigDecimal("78.486700"), riderProfile.getLastLocationAt(), false
        );
        offlineState.reserveCapacity();
        offlineState.promoteReservedToActive();

        when(riderProfileRepository.markOfflineById(eq(riderId), any())).thenReturn(1);
        when(riderProfileRepository.findById(riderId)).thenReturn(Optional.of(offlineState));

        RiderProfileResponse res = service.goOffline(riderPrincipal, riderId);

        assertThat(res.online()).isFalse();
        assertThat(res.activeCapacity()).isEqualTo(1);
        verify(riderGeoStore).removeRider(riderId);
    }

    @Test
    void goOfflineReturns503WhenRedisRemovalFails() {
        when(riderProfileRepository.markOfflineById(eq(riderId), any())).thenReturn(1);
        when(riderProfileRepository.findById(riderId)).thenReturn(Optional.of(riderProfile));
        doThrow(new RedisConnectionFailureException("Redis down")).when(riderGeoStore).removeRider(riderId);

        assertThatThrownBy(() -> service.goOffline(riderPrincipal, riderId))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(a.getCode()).isEqualTo("REDIS_UNAVAILABLE");
                });
    }
}
