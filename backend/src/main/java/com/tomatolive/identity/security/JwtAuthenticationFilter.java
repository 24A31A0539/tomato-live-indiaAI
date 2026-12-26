package com.tomatolive.identity.security;

import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Authenticates Bearer JWT tokens and reloads current user status and active roles
 * directly from PostgreSQL on every request (no caching).
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final CustomerProfileRepository customerProfileRepository;
    private final RestaurantProfileRepository restaurantProfileRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final RestAuthenticationEntryPoint entryPoint;

    public JwtAuthenticationFilter(
            JwtService jwtService,
            UserRepository userRepository,
            UserRoleRepository userRoleRepository,
            CustomerProfileRepository customerProfileRepository,
            RestaurantProfileRepository restaurantProfileRepository,
            RiderProfileRepository riderProfileRepository,
            RestAuthenticationEntryPoint entryPoint
    ) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
        this.customerProfileRepository = customerProfileRepository;
        this.restaurantProfileRepository = restaurantProfileRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = header.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            entryPoint.writeError(response, request.getRequestURI(),
                    HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "Bearer token is empty.");
            return;
        }

        final UUID userId;
        try {
            Claims claims = jwtService.parseAndVerify(token);
            userId = jwtService.extractUserId(claims);
        } catch (JwtException | IllegalArgumentException ex) {
            entryPoint.writeError(response, request.getRequestURI(),
                    HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "Authentication token is invalid or expired.");
            return;
        }

        Optional<User> userOpt = userRepository.findById(userId);
        if (userOpt.isEmpty()) {
            entryPoint.writeError(response, request.getRequestURI(),
                    HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "User account no longer exists.");
            return;
        }

        User user = userOpt.get();
        // Always reject SUSPENDED users immediately, even if active roles exist
        if (user.getStatus() == UserStatus.SUSPENDED) {
            entryPoint.writeError(response, request.getRequestURI(),
                    HttpStatus.FORBIDDEN, "ACCOUNT_SUSPENDED", "This account has been suspended.");
            return;
        }

        Set<RoleName> activeRoles = EnumSet.noneOf(RoleName.class);
        for (UserRole userRole : userRoleRepository.findByUserIdAndActiveTrue(user.getId())) {
            activeRoles.add(userRole.getRole());
        }

        if (activeRoles.isEmpty()) {
            entryPoint.writeError(response, request.getRequestURI(),
                    HttpStatus.FORBIDDEN, "NO_ACTIVE_ROLES", "This account has no active roles.");
            return;
        }

        UUID customerId = activeRoles.contains(RoleName.CUSTOMER)
                ? customerProfileRepository.findByUserId(user.getId()).map(CustomerProfile::getId).orElse(null)
                : null;
        UUID restaurantId = activeRoles.contains(RoleName.RESTAURANT)
                ? restaurantProfileRepository.findByUserId(user.getId()).map(RestaurantProfile::getId).orElse(null)
                : null;
        UUID riderId = activeRoles.contains(RoleName.RIDER)
                ? riderProfileRepository.findByUserId(user.getId()).map(RiderProfile::getId).orElse(null)
                : null;

        AuthenticatedUser principal = new AuthenticatedUser(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getStatus(),
                user.isEmailVerified(),
                Set.copyOf(activeRoles),
                customerId,
                restaurantId,
                riderId
        );

        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);

        filterChain.doFilter(request, response);
    }
}
