package com.tomatolive.identity.repository;

import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.UserRole;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRoleRepository extends JpaRepository<UserRole, UUID> {

    List<UserRole> findByUserIdAndActiveTrue(UUID userId);

    Optional<UserRole> findByUserIdAndRole(UUID userId, RoleName role);

    boolean existsByUserIdAndRoleAndActiveTrue(UUID userId, RoleName role);

    boolean existsByRole(RoleName role);
}
