package com.tomatolive.identity.repository;

import com.tomatolive.identity.domain.RiderProfile;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderProfileRepository extends JpaRepository<RiderProfile, UUID> {

    Optional<RiderProfile> findByUserId(UUID userId);

    @Query("SELECT r.id FROM RiderProfile r WHERE r.user.id = :userId")
    Optional<UUID> findIdByUserId(@Param("userId") UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RiderProfile r WHERE r.id = :id")
    Optional<RiderProfile> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Always locks riders in ascending UUID order to eliminate deadlocks across parallel offers.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RiderProfile r WHERE r.id IN :ids ORDER BY r.id ASC")
    List<RiderProfile> findByIdsForUpdateSorted(@Param("ids") Collection<UUID> ids);

    /**
     * Unlocked shortlist query eliminating N+1 user/role checks before selecting nearest riders to lock.
     */
    @Query("""
            SELECT r.id FROM RiderProfile r
            WHERE r.id IN :ids
              AND r.online = true
              AND r.lastLocationAt IS NOT NULL
              AND r.lastLocationAt >= :cutoff
              AND (r.activeCapacity + r.reservedCapacity) < r.maxCapacity
              AND EXISTS (
                  SELECT 1 FROM User u
                  WHERE u.id = r.user.id
                    AND u.status <> 'SUSPENDED'
              )
              AND EXISTS (
                  SELECT 1 FROM UserRole ur
                  WHERE ur.user.id = r.user.id
                    AND ur.role = 'RIDER'
                    AND ur.active = true
              )
            """)
    List<UUID> findEligibleRiderIds(@Param("ids") Collection<UUID> ids, @Param("cutoff") Instant cutoff);

    /**
     * Single-query PESSIMISTIC_WRITE lock re-verifying all eligibility rules directly in PostgreSQL
     * (only locks rider_profiles rows; zero N+1 queries while holding locks; ascending UUID order).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM RiderProfile r
            WHERE r.id IN :ids
              AND r.online = true
              AND r.lastLocationAt IS NOT NULL
              AND r.lastLocationAt >= :cutoff
              AND (r.activeCapacity + r.reservedCapacity) < r.maxCapacity
              AND EXISTS (
                  SELECT 1 FROM User u
                  WHERE u.id = r.user.id
                    AND u.status <> 'SUSPENDED'
              )
              AND EXISTS (
                  SELECT 1 FROM UserRole ur
                  WHERE ur.user.id = r.user.id
                    AND ur.role = 'RIDER'
                    AND ur.active = true
              )
            ORDER BY r.id ASC
            """)
    List<RiderProfile> findEligibleByIdsForUpdateSorted(
            @Param("ids") Collection<UUID> ids,
            @Param("cutoff") Instant cutoff
    );

    /**
     * Strict monotonic GPS update: equal or older timestamps never overwrite PostgreSQL coordinates.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE RiderProfile r
               SET r.lastLatitude = :lat,
                   r.lastLongitude = :lng,
                   r.lastLocationAt = :ts,
                   r.online = :online,
                   r.updatedAt = :now
             WHERE r.id = :id
               AND (r.lastLocationAt IS NULL OR r.lastLocationAt < :ts)
            """)
    int updateLocationIfNewer(
            @Param("id") UUID id,
            @Param("lat") BigDecimal lat,
            @Param("lng") BigDecimal lng,
            @Param("ts") Instant ts,
            @Param("online") boolean online,
            @Param("now") Instant now
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE RiderProfile r
               SET r.online = false,
                   r.updatedAt = :now
             WHERE r.id = :id
            """)
    int markOfflineById(@Param("id") UUID id, @Param("now") Instant now);

    @Query("""
            SELECT r FROM RiderProfile r
            WHERE r.online = true
              AND (r.lastLocationAt IS NULL OR r.lastLocationAt < :cutoff)
            """)
    List<RiderProfile> findStaleOnlineRiders(@Param("cutoff") Instant cutoff);

    @Query("""
            SELECT r FROM RiderProfile r
            WHERE r.online = true
              AND r.lastLocationAt IS NOT NULL
              AND r.lastLocationAt >= :cutoff
              AND r.lastLatitude IS NOT NULL
              AND r.lastLongitude IS NOT NULL
            """)
    List<RiderProfile> findFreshOnlineRiders(@Param("cutoff") Instant cutoff);
}
