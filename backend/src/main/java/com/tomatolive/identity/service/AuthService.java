package com.tomatolive.identity.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.api.dto.AuthResponse;
import com.tomatolive.identity.api.dto.LoginRequest;
import com.tomatolive.identity.api.dto.RegisterCustomerRequest;
import com.tomatolive.identity.api.dto.UserProfileResponse;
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
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.identity.security.JwtService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final CustomerProfileRepository customerProfileRepository;
    private final RestaurantProfileRepository restaurantProfileRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private EmailVerificationService emailVerificationService;

    public AuthService(
            UserRepository userRepository,
            UserRoleRepository userRoleRepository,
            CustomerProfileRepository customerProfileRepository,
            RestaurantProfileRepository restaurantProfileRepository,
            RiderProfileRepository riderProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
        this.customerProfileRepository = customerProfileRepository;
        this.restaurantProfileRepository = restaurantProfileRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Autowired(required = false)
    public void setEmailVerificationService(EmailVerificationService emailVerificationService) {
        this.emailVerificationService = emailVerificationService;
    }

    /**
     * Public registration is strictly limited to CUSTOMER accounts.
     * Email verification remains separate: newly registered customers start as
     * PENDING_VERIFICATION with emailVerified=false.
     */
    @Transactional
    public AuthResponse registerCustomer(RegisterCustomerRequest request) {
        String normalizedEmail = User.normalizeEmail(request.email());
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_ALREADY_EXISTS",
                    "An account with this email already exists.");
        }

        String passwordHash = passwordEncoder.encode(request.password());
        User user = new User(normalizedEmail, passwordHash, request.fullName(), request.phone());
        user = userRepository.save(user);

        UserRole customerRole = new UserRole(user, RoleName.CUSTOMER, null);
        userRoleRepository.save(customerRole);

        CustomerProfile profile = new CustomerProfile(user);
        profile = customerProfileRepository.save(profile);

        if (emailVerificationService != null) {
            emailVerificationService.issueTokenAndScheduleEmail(user);
        }

        Set<RoleName> roles = Set.of(RoleName.CUSTOMER);
        String token = jwtService.generateToken(
                user.getId(),
                user.getEmail(),
                roles,
                profile.getId(),
                null,
                null
        );

        return new AuthResponse(
                token,
                "Bearer",
                jwtService.getExpirationSeconds(),
                new UserProfileResponse(
                        user.getId(),
                        user.getEmail(),
                        user.getFullName(),
                        user.getPhone(),
                        user.getStatus(),
                        user.isEmailVerified(),
                        roles,
                        profile.getId(),
                        null,
                        null
                )
        );
    }

    /**
     * Authenticates any approved user role. PENDING_VERIFICATION customers are permitted
     * to log in with their verification status returned; SUSPENDED users are always rejected.
     */
    @Transactional
    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = User.normalizeEmail(request.email());
        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password."));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password.");
        }

        // Always reject SUSPENDED users even if they still have active user_roles rows
        if (user.getStatus() == UserStatus.SUSPENDED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_SUSPENDED", "This account has been suspended.");
        }

        Set<RoleName> activeRoles = EnumSet.noneOf(RoleName.class);
        for (UserRole role : userRoleRepository.findByUserIdAndActiveTrue(user.getId())) {
            activeRoles.add(role.getRole());
        }

        if (activeRoles.isEmpty()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NO_ACTIVE_ROLES", "This account has no active roles.");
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

        user.recordLogin(Instant.now());
        userRepository.save(user);

        Set<RoleName> immutableRoles = Set.copyOf(activeRoles);
        String token = jwtService.generateToken(
                user.getId(),
                user.getEmail(),
                immutableRoles,
                customerId,
                restaurantId,
                riderId
        );

        return new AuthResponse(
                token,
                "Bearer",
                jwtService.getExpirationSeconds(),
                new UserProfileResponse(
                        user.getId(),
                        user.getEmail(),
                        user.getFullName(),
                        user.getPhone(),
                        user.getStatus(),
                        user.isEmailVerified(),
                        immutableRoles,
                        customerId,
                        restaurantId,
                        riderId
                )
        );
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUser(AuthenticatedUser principal) {
        User user = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                        "User account no longer exists."));
        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getPhone(),
                principal.status(),
                principal.emailVerified(),
                principal.roles(),
                principal.customerId(),
                principal.restaurantId(),
                principal.riderId()
        );
    }
}
