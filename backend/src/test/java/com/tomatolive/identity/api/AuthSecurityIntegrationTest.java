package com.tomatolive.identity.api;

import com.tomatolive.common.error.GlobalExceptionHandler;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import com.tomatolive.identity.security.JwtAuthenticationFilter;
import com.tomatolive.identity.security.JwtService;
import com.tomatolive.identity.security.RestAccessDeniedHandler;
import com.tomatolive.identity.security.RestAuthenticationEntryPoint;
import com.tomatolive.identity.security.SecurityConfig;
import com.tomatolive.identity.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, AuthSecurityIntegrationTest.ProtectedProbeController.class})
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AuthSecurityIntegrationTest.ProtectedProbeController.class
})
@TestPropertySource(properties = {
        "app.jwt.secret=integration-test-jwt-secret-key-at-least-32-bytes",
        "app.jwt.expiration-seconds=3600",
        "app.jwt.issuer=tomato-live"
})
class AuthSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockBean
    private AuthService authService;

    @MockBean
    private UserRepository userRepository;

    @MockBean
    private UserRoleRepository userRoleRepository;

    @MockBean
    private CustomerProfileRepository customerProfileRepository;

    @MockBean
    private RestaurantProfileRepository restaurantProfileRepository;

    @MockBean
    private RiderProfileRepository riderProfileRepository;

    @RestController
    static class ProtectedProbeController {
        @GetMapping("/api/admin/probe")
        String admin() {
            return "ok-admin";
        }

        @GetMapping("/api/restaurant/probe")
        String restaurant() {
            return "ok-restaurant";
        }

        @GetMapping("/api/riders/probe")
        String rider() {
            return "ok-rider";
        }
    }

    @Test
    void unauthenticatedAccessReturnsJson401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void invalidJwtReturnsJson401() throws Exception {
        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-real-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void suspendedUserWithValidJwtAndActiveRoleIsRejectedWith403() throws Exception {
        UUID userId = UUID.randomUUID();
        User suspended = new User("suspended@example.com", "hash", "Suspended User", null);
        ReflectionTestUtils.setField(suspended, "id", userId);
        suspended.setStatus(UserStatus.SUSPENDED);

        String token = jwtService.generateToken(
                userId, suspended.getEmail(), Set.of(RoleName.CUSTOMER), null, null, null
        );
        when(userRepository.findById(userId)).thenReturn(Optional.of(suspended));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
    }

    @Test
    void roleBasedAuthorizationEnforcedAcrossRoles() throws Exception {
        UUID customerId = mockActiveUser("cust@example.com", RoleName.CUSTOMER);
        String customerToken = jwtService.generateToken(
                customerId, "cust@example.com", Set.of(RoleName.CUSTOMER), null, null, null
        );

        UUID restaurantId = mockActiveUser("rest@example.com", RoleName.RESTAURANT);
        String restaurantToken = jwtService.generateToken(
                restaurantId, "rest@example.com", Set.of(RoleName.RESTAURANT), null, null, null
        );

        UUID riderId = mockActiveUser("rider@example.com", RoleName.RIDER);
        String riderToken = jwtService.generateToken(
                riderId, "rider@example.com", Set.of(RoleName.RIDER), null, null, null
        );

        UUID adminId = mockActiveUser("admin@example.com", RoleName.ADMIN);
        String adminToken = jwtService.generateToken(
                adminId, "admin@example.com", Set.of(RoleName.ADMIN), null, null, null
        );

        mockMvc.perform(get("/api/admin/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get("/api/restaurant/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/riders/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/restaurant/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/riders/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/riders/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void registerValidatesEmailAndBlankFields() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"\",\"email\":\"not-an-email\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.details.fullName").exists())
                .andExpect(jsonPath("$.details.email").exists())
                .andExpect(jsonPath("$.details.password").exists());
    }

    private UUID mockActiveUser(String email, RoleName role) {
        UUID userId = UUID.randomUUID();
        User user = new User(email, "hash", "Test " + role, null);
        ReflectionTestUtils.setField(user, "id", userId);
        user.setStatus(UserStatus.ACTIVE);

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRoleRepository.findByUserIdAndActiveTrue(userId))
                .thenReturn(List.of(new UserRole(user, role, null)));
        return userId;
    }
}
