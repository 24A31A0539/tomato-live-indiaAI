package com.tomatolive.rider.repository;

import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.rider.domain.RiderApplication;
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

public interface RiderApplicationRepository extends JpaRepository<RiderApplication, UUID> {

    List<RiderApplication> findByUserIdOrderByCreatedAtDesc(UUID userId);

    boolean existsByUserIdAndStatus(UUID userId, ApplicationStatus status);

    @EntityGraph(attributePaths = {"user", "reviewedBy"})
    Page<RiderApplication> findByStatusOrderByCreatedAtAsc(ApplicationStatus status, Pageable pageable);

    @EntityGraph(attributePaths = {"user", "reviewedBy"})
    Page<RiderApplication> findAllByOrderByCreatedAtDesc(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM RiderApplication a WHERE a.id = :id")
    Optional<RiderApplication> findByIdForUpdate(@Param("id") UUID id);
}
