package com.tomatolive.identity.repository;

import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.UserStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface RestaurantProfileRepository extends JpaRepository<RestaurantProfile, UUID> {

    Optional<RestaurantProfile> findByUserId(UUID userId);

    boolean existsByUserId(UUID userId);

    @Query("""
            SELECT r FROM RestaurantProfile r
            JOIN r.user u
            WHERE u.status <> :suspendedStatus
              AND EXISTS (
                  SELECT ur.id FROM UserRole ur
                  WHERE ur.user.id = u.id
                    AND ur.role = :restaurantRole
                    AND ur.active = true
              )
              AND (:openOnly = false OR r.open = true)
              AND (:query IS NULL OR :query = ''
                   OR LOWER(r.restaurantName) LIKE LOWER(CONCAT('%', :query, '%'))
                   OR LOWER(COALESCE(r.description, '')) LIKE LOWER(CONCAT('%', :query, '%')))
            ORDER BY r.restaurantName ASC
            """)
    Page<RestaurantProfile> findPublicRestaurants(
            @Param("suspendedStatus") UserStatus suspendedStatus,
            @Param("restaurantRole") RoleName restaurantRole,
            @Param("openOnly") boolean openOnly,
            @Param("query") String query,
            Pageable pageable
    );

    @Query("""
            SELECT r FROM RestaurantProfile r
            JOIN r.user u
            WHERE r.id = :restaurantId
              AND u.status <> :suspendedStatus
              AND EXISTS (
                  SELECT ur.id FROM UserRole ur
                  WHERE ur.user.id = u.id
                    AND ur.role = :restaurantRole
                    AND ur.active = true
              )
            """)
    Optional<RestaurantProfile> findPublicById(
            @Param("restaurantId") UUID restaurantId,
            @Param("suspendedStatus") UserStatus suspendedStatus,
            @Param("restaurantRole") RoleName restaurantRole
    );
}
