package com.tomatolive.identity.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.api.dto.AuthResponse;
import com.tomatolive.identity.api.dto.LoginRequest;
import com.tomatolive.identity.api.dto.RegisterCustomerRequest;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import com.tomatolive.identity.security.JwtProperties;
import com.tomatolive.identity.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private UserRoleRepository userRoleRepository;
    @Mock
    private CustomerProfileRepository customerProfileRepository;
    @Mock
    private RestaurantProfileRepository restaurantProfileRepository;
    @Mock
    private RiderProfileRepository riderProfileRepository;

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        jwtService = new JwtService(new JwtProperties(
                "unit-test-secret-key-at-least-32-bytes-long-ok", 3600, "tomato-live"
        ));
        authService = new AuthService(
                userRepository, userRoleRepository, customerProfileRepository,
                restaurantProfileRepository, riderProfileRepository, passwordEncoder, jwtService
        );
    }

    @Test
    void registerCustomerHashesPasswordNormalizesEmailAndStartsPendingVerification() {
        when(userRepository.existsByEmail("asha@example.com")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            return u;
        });
        when(customerProfileRepository.save(any(CustomerProfile.class))).thenAnswer(inv -> {
            CustomerProfile p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        AuthResponse response = authService.registerCustomer(
                new RegisterCustomerRequest("Asha Rao", "  Asha@Example.com  ", "StrongPass123!", "9999999999")
        );

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        org.mockito.Mockito.verify(userRepository).save(userCaptor.capture());
        User saved = userCaptor.getValue();

        assertThat(saved.getEmail()).isEqualTo("asha@example.com");
        assertThat(saved.getPasswordHash()).isNotEqualTo("StrongPass123!");
        assertThat(saved.getPasswordHash()).startsWith("$2");
        assertThat(passwordEncoder.matches("StrongPass123!", saved.getPasswordHash())).isTrue();
        assertThat(saved.getStatus()).isEqualTo(UserStatus.PENDING_VERIFICATION);
        assertThat(saved.isEmailVerified()).isFalse();

        assertThat(response.user().roles()).containsExactly(RoleName.CUSTOMER);
        assertThat(response.user().status()).isEqualTo(UserStatus.PENDING_VERIFICATION);
        assertThat(response.user().emailVerified()).isFalse();
        assertThat(response.accessToken()).isNotBlank();
    }

    @Test
    void registerCustomerRejectsDuplicateEmail() {
        when(userRepository.existsByEmail("dup@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.registerCustomer(
                new RegisterCustomerRequest("Dup", "DUP@example.com", "Password123!", null)
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void pendingVerificationCustomerCanLoginAndSeesActualVerificationStatus() {
        User user = new User("pending@example.com", passwordEncoder.encode("Password123!"), "Pending User", null);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        CustomerProfile profile = new CustomerProfile(user);
        ReflectionTestUtils.setField(profile, "id", UUID.randomUUID());

        when(userRepository.findByEmail("pending@example.com")).thenReturn(Optional.of(user));
        when(userRoleRepository.findByUserIdAndActiveTrue(user.getId()))
                .thenReturn(List.of(new UserRole(user, RoleName.CUSTOMER, null)));
        when(customerProfileRepository.findByUserId(user.getId())).thenReturn(Optional.of(profile));

        AuthResponse response = authService.login(new LoginRequest("Pending@Example.com", "Password123!"));

        assertThat(response.user().status()).isEqualTo(UserStatus.PENDING_VERIFICATION);
        assertThat(response.user().emailVerified()).isFalse();
        assertThat(response.user().customerId()).isEqualTo(profile.getId());
    }

    @Test
    void loginRejectsSuspendedUserEvenWithActiveRoles() {
        User user = new User("bad@example.com", passwordEncoder.encode("Password123!"), "Bad User", null);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        user.setStatus(UserStatus.SUSPENDED);

        when(userRepository.findByEmail("bad@example.com")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest("bad@example.com", "Password123!")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getCode()).isEqualTo("ACCOUNT_SUSPENDED");
                });
    }

    @Test
    void loginRejectsWrongPassword() {
        User user = new User("user@example.com", passwordEncoder.encode("CorrectPass123!"), "User", null);
        when(userRepository.findByEmail("user@example.com")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest("user@example.com", "WrongPass123!")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }
}
