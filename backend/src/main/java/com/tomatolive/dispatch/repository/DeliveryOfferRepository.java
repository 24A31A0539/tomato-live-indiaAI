package com.tomatolive.dispatch.repository;

import com.tomatolive.dispatch.domain.DeliveryOffer;
import com.tomatolive.dispatch.domain.DeliveryOfferStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryOfferRepository extends JpaRepository<DeliveryOffer, UUID> {

    @Query("""
            SELECT o FROM DeliveryOffer o
            WHERE o.rider.id = :riderId
              AND o.status = 'PENDING'
              AND o.expiresAt > :now
            ORDER BY o.createdAt ASC
            """)
    List<DeliveryOffer> findActivePendingForRider(@Param("riderId") UUID riderId, @Param("now") Instant now);

    @Query("SELECT o.rider.id FROM DeliveryOffer o WHERE o.order.id = :orderId")
    List<UUID> findOfferedRiderIds(@Param("orderId") UUID orderId);

    @Query("SELECT DISTINCT o.rider.id FROM DeliveryOffer o WHERE o.order.id = :orderId AND o.status = 'PENDING'")
    List<UUID> findPendingRiderIdsByOrderId(@Param("orderId") UUID orderId);

    @Query("SELECT DISTINCT o.rider.id FROM DeliveryOffer o WHERE o.order.id = :orderId AND o.status IN ('PENDING', 'ACCEPTED')")
    List<UUID> findActiveRiderIdsByOrderId(@Param("orderId") UUID orderId);

    @Query("SELECT COUNT(o) FROM DeliveryOffer o WHERE o.order.id = :orderId AND o.status = :status")
    long countByOrderIdAndStatus(@Param("orderId") UUID orderId, @Param("status") DeliveryOfferStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DeliveryOffer o WHERE o.order.id = :orderId AND o.status = 'PENDING' ORDER BY o.id ASC")
    List<DeliveryOffer> findPendingByOrderIdForUpdate(@Param("orderId") UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DeliveryOffer o WHERE o.order.id = :orderId AND o.status IN ('PENDING', 'ACCEPTED') ORDER BY o.id ASC")
    List<DeliveryOffer> findActiveByOrderIdForUpdate(@Param("orderId") UUID orderId);

    @Query("""
            SELECT o.id AS offerId, o.order.id AS orderId, o.rider.id AS riderId
            FROM DeliveryOffer o
            WHERE o.status = 'PENDING'
              AND o.expiresAt <= :now
            ORDER BY o.expiresAt ASC
            """)
    List<ExpiredOfferProjection> findExpiredPendingOffers(@Param("now") Instant now);

    @Query("""
            SELECT o.id AS offerId, o.order.id AS orderId, o.rider.id AS riderId
            FROM DeliveryOffer o
            WHERE o.id = :offerId
            """)
    Optional<ExpiredOfferProjection> findIdsByOfferId(@Param("offerId") UUID offerId);

    interface ExpiredOfferProjection {
        UUID getOfferId();
        UUID getOrderId();
        UUID getRiderId();
    }

    @Query("""
            SELECT o.status AS status, COUNT(o) AS count
            FROM DeliveryOffer o
            WHERE o.order.id = :orderId
            GROUP BY o.status
            """)
    List<OfferStatusCountProjection> countGroupedByStatusForOrder(@Param("orderId") UUID orderId);

    interface OfferStatusCountProjection {
        DeliveryOfferStatus getStatus();
        long getCount();
    }
}
