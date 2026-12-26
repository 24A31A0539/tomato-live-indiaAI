package com.tomatolive.catalog.repository;

import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.catalog.domain.RestaurantApplication;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RestaurantApplicationRepository extends JpaRepository<RestaurantApplication, UUID> {

    List<RestaurantApplication> findByUserIdOrderByCreatedAtDesc(UUID userId);

    boolean existsByUserIdAndStatus(UUID userId, ApplicationStatus status);

    @EntityGraph(attributePaths = {"user", "reviewedBy"})
    Page<RestaurantApplication> findByStatusOrderByCreatedAtAsc(ApplicationStatus status, Pageable pageable);

    @EntityGraph(attributePaths = {"user", "reviewedBy"})
    Page<RestaurantApplication> findAllByOrderByCreatedAtDesc(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM RestaurantApplication a WHERE a.id = :id")
    Optional<RestaurantApplication> findByIdForUpdate(@Param("id") UUID id);
}
