package com.tomatolive.catalog.repository;

import com.tomatolive.catalog.domain.MenuItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface MenuItemRepository extends JpaRepository<MenuItem, UUID> {

    List<MenuItem> findByRestaurantIdOrderByCategoryAscNameAsc(UUID restaurantId);

    @Query("""
            SELECT COUNT(m) > 0 FROM MenuItem m
            WHERE m.restaurant.id = :restaurantId
              AND LOWER(TRIM(m.name)) = LOWER(TRIM(:name))
            """)
    boolean existsDuplicateName(@Param("restaurantId") UUID restaurantId, @Param("name") String name);

    @Query("""
            SELECT COUNT(m) > 0 FROM MenuItem m
            WHERE m.restaurant.id = :restaurantId
              AND m.id <> :excludeId
              AND LOWER(TRIM(m.name)) = LOWER(TRIM(:name))
            """)
    boolean existsDuplicateNameExcludingId(
            @Param("restaurantId") UUID restaurantId,
            @Param("excludeId") UUID excludeId,
            @Param("name") String name
    );

    @Query("""
            SELECT m FROM MenuItem m
            WHERE m.restaurant.id = :restaurantId
              AND (:availableOnly = false OR m.available = true)
              AND (:vegOnly = false OR m.veg = true)
              AND (:category IS NULL OR :category = '' OR LOWER(COALESCE(m.category, '')) = LOWER(:category))
              AND (:query IS NULL OR :query = ''
                   OR LOWER(m.name) LIKE LOWER(CONCAT('%', :query, '%'))
                   OR LOWER(COALESCE(m.description, '')) LIKE LOWER(CONCAT('%', :query, '%')))
            ORDER BY COALESCE(m.category, ''), m.name ASC
            """)
    List<MenuItem> findPublicMenuItems(
            @Param("restaurantId") UUID restaurantId,
            @Param("availableOnly") boolean availableOnly,
            @Param("vegOnly") boolean vegOnly,
            @Param("category") String category,
            @Param("query") String query
    );
}
