package com.tomatolive.identity.security;

import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.UserStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Authenticated principal loaded from PostgreSQL on each JWT request.
 */
public record AuthenticatedUser(
        UUID userId,
        String email,
        String fullName,
        UserStatus status,
        boolean emailVerified,
        Set<RoleName> roles,
        UUID customerId,
        UUID restaurantId,
        UUID riderId
) {
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return roles.stream()
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role.name()))
                .toList();
    }

    public boolean hasRole(RoleName role) {
        return roles.contains(role);
    }
}
