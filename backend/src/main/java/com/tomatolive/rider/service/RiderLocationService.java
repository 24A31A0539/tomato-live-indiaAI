package com.tomatolive.rider.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderRepository.ActiveRiderOrderRow;
import com.tomatolive.rider.api.dto.RiderLocationResponse;
import com.tomatolive.rider.api.dto.RiderProfileResponse;
import com.tomatolive.rider.api.dto.UpdateRiderLocationRequest;
import com.tomatolive.tracking.api.dto.EtaPayload;
import com.tomatolive.tracking.api.dto.TrackingLocationPayload;
import com.tomatolive.tracking.api.dto.TrackingRiderOfflinePayload;
import com.tomatolive.tracking.service.EtaProvider;
import com.tomatolive.tracking.service.TrackingEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RiderLocationService {

    private static final Logger log = LoggerFactory.getLogger(RiderLocationService.class);

    private final RiderProfileRepository riderProfileRepository;
    private final RiderGeoStore riderGeoStore;
    private final DispatchProperties dispatchProperties;
    private final TransactionTemplate transactionTemplate;
    private OrderRepository orderRepository;
    private EtaProvider etaProvider;
    private TrackingEventPublisher trackingEventPublisher;

    public RiderLocationService(
            RiderProfileRepository riderProfileRepository,
            RiderGeoStore riderGeoStore,
            DispatchProperties dispatchProperties,
            TransactionTemplate transactionTemplate
    ) {
        this.riderProfileRepository = riderProfileRepository;
        this.riderGeoStore = riderGeoStore;
        this.dispatchProperties = dispatchProperties;
        this.transactionTemplate = transactionTemplate;
    }

    @Autowired(required = false)
    public void configureTracking(
            OrderRepository orderRepository,
            EtaProvider etaProvider,
            TrackingEventPublisher trackingEventPublisher
    ) {
        this.orderRepository = orderRepository;
        this.etaProvider = etaProvider;
        this.trackingEventPublisher = trackingEventPublisher;
    }

    /**
     * Ingests a rider GPS update with strict monotonicity in PostgreSQL and atomic Redis sync.
     *
     * PostgreSQL is committed BEFORE writing to Redis (never holding a DB lock during Redis I/O).
     * Equal-timestamp or out-of-order requests still sync the authoritative PostgreSQL coordinates
     * to Redis so a retry after a transient Redis failure repairs Redis cleanly.
     */
    public RiderLocationResponse updateLocation(
            AuthenticatedUser caller,
            UUID riderId,
            UpdateRiderLocationRequest request
    ) {
        enforceRiderOwnershipOrAdmin(caller, riderId);

        Instant serverNow = Instant.now();
        Instant effectiveTs = request.timestamp() == null ? serverNow : request.timestamp();

        long maxSkewSeconds = Math.max(0L, dispatchProperties.locationFutureSkewSeconds());
        if (effectiveTs.isAfter(serverNow.plusSeconds(maxSkewSeconds))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LOCATION_TIMESTAMP",
                    "Location timestamp cannot be more than " + maxSkewSeconds + " seconds in the future.");
        }

        BigDecimal lat = request.lat().setScale(6, RoundingMode.HALF_UP);
        BigDecimal lng = request.lng().setScale(6, RoundingMode.HALF_UP);
        long offlineMillis = dispatchProperties.resolvedRiderOfflineMillis();
        boolean incomingFresh = !effectiveTs.isBefore(serverNow.minusMillis(offlineMillis));

        // Phase 1: Short PostgreSQL transaction (no Redis I/O inside transaction)
        PgLocationResult pgResult = transactionTemplate.execute(status -> {
            RiderProfile existing = riderProfileRepository.findById(riderId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND",
                            "Rider profile not found."));

            int updated = riderProfileRepository.updateLocationIfNewer(
                    riderId, lat, lng, effectiveTs, incomingFresh, serverNow
            );
            RiderProfile authoritative = riderProfileRepository.findById(riderId)
                    .orElse(existing);

            return new PgLocationResult(
                    updated > 0,
                    authoritative.getLastLatitude(),
                    authoritative.getLastLongitude(),
                    authoritative.getLastLocationAt(),
                    authoritative.isOnline()
            );
        });

        if (pgResult == null) {
            throw new IllegalStateException("Location update transaction returned no result.");
        }

        // Phase 2: Atomic Redis GEO + TTL sync using authoritative PostgreSQL state
        if (pgResult.latitude() != null && pgResult.longitude() != null && pgResult.timestamp() != null) {
            long ageMs = Math.max(0L, Duration.between(pgResult.timestamp(), serverNow).toMillis());
            long remainingTtlMs = offlineMillis - ageMs;
            try {
                riderGeoStore.upsertLocationAtomic(
                        riderId,
                        pgResult.latitude(),
                        pgResult.longitude(),
                        pgResult.timestamp().toEpochMilli(),
                        remainingTtlMs
                );
            } catch (DataAccessException ex) {
                log.error("Failed to sync rider {} location to Redis after PostgreSQL commit", riderId, ex);
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REDIS_UNAVAILABLE",
                        "Location persisted in database, but live GEO index is temporarily unavailable. Please retry.");
            }
        }

        if (pgResult.accepted() && pgResult.online()) {
            publishTrackingLocations(riderId, pgResult.latitude(), pgResult.longitude(), pgResult.timestamp(), serverNow);
        }

        return new RiderLocationResponse(
                riderId,
                pgResult.latitude(),
                pgResult.longitude(),
                pgResult.timestamp(),
                pgResult.online(),
                pgResult.accepted()
        );
    }

    /**
     * Returns the authenticated rider's profile, capacity, and last location metadata.
     */
    public RiderProfileResponse getProfile(AuthenticatedUser caller, UUID riderId) {
        enforceRiderOwnershipOrAdmin(caller, riderId);
        RiderProfile profile = transactionTemplate.execute(status ->
                riderProfileRepository.findById(riderId)
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND",
                                "Rider profile not found.")));
        if (profile == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND", "Rider profile not found.");
        }
        return RiderProfileResponse.from(profile);
    }

    /**
     * Immediately marks the rider offline without touching active deliveries or capacity,
     * removes them from Redis GEO + location metadata, and notifies active tracking streams.
     */
    public RiderProfileResponse goOffline(AuthenticatedUser caller, UUID riderId) {
        enforceRiderOwnershipOrAdmin(caller, riderId);

        Instant now = Instant.now();
        RiderProfileResponse updated = transactionTemplate.execute(status -> {
            int count = riderProfileRepository.markOfflineById(riderId, now);
            if (count == 0) {
                throw new ApiException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND",
                        "Rider profile not found.");
            }
            RiderProfile profile = riderProfileRepository.findById(riderId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND",
                            "Rider profile not found."));
            return RiderProfileResponse.from(profile);
        });

        if (updated == null) {
            throw new IllegalStateException("Go-offline transaction returned no result.");
        }

        try {
            riderGeoStore.removeRider(riderId);
        } catch (DataAccessException ex) {
            log.error("Failed to remove rider {} from Redis GEO during go-offline", riderId, ex);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REDIS_UNAVAILABLE",
                    "Rider marked offline in database, but live GEO index is temporarily unavailable. Please retry.");
        }

        publishRiderOffline(riderId, updated.lastLocationAt(), now);
        return updated;
    }

    private void publishRiderOffline(UUID riderId, Instant lastLocationAt, Instant now) {
        if (orderRepository == null || trackingEventPublisher == null) {
            return;
        }
        try {
            long offlineMillis = dispatchProperties.resolvedRiderOfflineMillis();
            boolean locationStale = lastLocationAt == null
                    || lastLocationAt.isBefore(now.minusMillis(offlineMillis));
            List<ActiveRiderOrderRow> activeOrders = orderRepository.findActiveOrdersByRiderId(riderId);
            for (ActiveRiderOrderRow order : activeOrders) {
                trackingEventPublisher.publishRiderOffline(new TrackingRiderOfflinePayload(
                        order.getOrderId(),
                        riderId,
                        false,
                        locationStale,
                        lastLocationAt,
                        now
                ));
            }
        } catch (Exception ex) {
            log.warn("Failed to publish rider_offline tracking event for rider {}: {}", riderId, ex.getMessage());
        }
    }

    private void publishTrackingLocations(
            UUID riderId,
            BigDecimal lat,
            BigDecimal lng,
            Instant locationTs,
            Instant now
    ) {
        if (orderRepository == null || etaProvider == null || trackingEventPublisher == null) {
            return;
        }
        try {
            List<ActiveRiderOrderRow> activeOrders = orderRepository.findActiveOrdersByRiderId(riderId);
            for (ActiveRiderOrderRow order : activeOrders) {
                EtaPayload eta = etaProvider.calculateEta(
                        order.getOrderId(),
                        order.getStatus(),
                        order.getRestaurantLat(),
                        order.getRestaurantLng(),
                        order.getDeliveryLat(),
                        order.getDeliveryLng(),
                        lat,
                        lng,
                        false,
                        now
                );
                trackingEventPublisher.publishLocation(new TrackingLocationPayload(
                        order.getOrderId(),
                        riderId,
                        lat,
                        lng,
                        locationTs,
                        true,
                        eta
                ));
            }
        } catch (Exception ex) {
            log.warn("Failed to publish live tracking location for rider {}: {}", riderId, ex.getMessage());
        }
    }

    private void enforceRiderOwnershipOrAdmin(AuthenticatedUser caller, UUID riderId) {
        if (caller.hasRole(RoleName.ADMIN)) {
            return;
        }
        if (caller.hasRole(RoleName.RIDER) && caller.riderId() != null && caller.riderId().equals(riderId)) {
            return;
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                "You do not have permission to update this rider's location.");
    }

    private record PgLocationResult(
            boolean accepted,
            BigDecimal latitude,
            BigDecimal longitude,
            Instant timestamp,
            boolean online
    ) {
    }
}
