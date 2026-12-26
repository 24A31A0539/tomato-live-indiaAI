package com.tomatolive.catalog.api;

import com.tomatolive.catalog.api.dto.AdminRestaurantApplicationResponse;
import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.catalog.service.RestaurantApplicationService;
import com.tomatolive.catalog.service.RestaurantCatalogService;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        PublicRestaurantController.class,
        OwnerRestaurantController.class,
        RestaurantApplicationController.class,
        AdminRestaurantApplicationController.class
})
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@TestPropertySource(properties = {
        "app.jwt.secret=catalog-security-test-secret-at-least-32-bytes-ok",
        "app.jwt.expiration-seconds=3600",
        "app.jwt.issuer=tomato-live"
})
class CatalogSecurityIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;

    @MockBean private RestaurantCatalogService catalogService;
    @MockBean private RestaurantApplicationService applicationService;
    @MockBean private UserRepository userRepository;
    @MockBean private UserRoleRepository userRoleRepository;
    @MockBean private CustomerProfileRepository customerProfileRepository;
    @MockBean private RestaurantProfileRepository restaurantProfileRepository;
    @MockBean private RiderProfileRepository riderProfileRepository;

    @Test
    void publicRestaurantListRequiresNoAuth() throws Exception {
        when(catalogService.listPublicRestaurants(null, false, 0, 20))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        mockMvc.perform(get("/api/restaurants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());
    }

    @Test
    void applicationEndpointRequiresAuth() throws Exception {
        mockMvc.perform(post("/api/applications/restaurant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void customerCannotAccessAdminOrOwnerEndpoints() throws Exception {
        String customerToken = tokenFor("cust@example.com", RoleName.CUSTOMER);

        mockMvc.perform(get("/api/admin/applications/restaurants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/restaurant/profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminRestaurantApplicationsReturnsApplicantIdentityWithoutSecrets() throws Exception {
        String adminToken = tokenFor("admin@example.com", RoleName.ADMIN);
        UUID appId = UUID.randomUUID();
        UUID applicantId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T10:00:00Z");
        AdminRestaurantApplicationResponse row = new AdminRestaurantApplicationResponse(
                appId, applicantId, "Meera Nair", "meera@example.com", "+91 90000 00201",
                "Spice Courtyard", "Coastal dishes", "FSSAI-1", "+91 40 2355 0000",
                "Hyderabad", new BigDecimal("17.415"), new BigDecimal("78.448"),
                ApplicationStatus.PENDING_APPROVAL, null, null, null, now, now
        );
        when(applicationService.listForAdminWithApplicant(ApplicationStatus.PENDING_APPROVAL, 0, 20))
                .thenReturn(new PageResponse<>(List.of(row), 0, 20, 1, 1));

        mockMvc.perform(get("/api/admin/applications/restaurants?status=PENDING_APPROVAL")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].applicantName").value("Meera Nair"))
                .andExpect(jsonPath("$.content[0].applicantEmail").value("meera@example.com"))
                .andExpect(jsonPath("$.content[0].applicantPhone").value("+91 90000 00201"))
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist())
                .andExpect(jsonPath("$.content[0].password").doesNotExist());
    }

    @Test
    void ownerEndpointRejectsNegativePrice() throws Exception {
        String ownerToken = tokenFor("owner@example.com", RoleName.RESTAURANT);

        mockMvc.perform(post("/api/restaurant/menu/items")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Dosa\",\"price\":-10.00}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.details.price").exists());
    }

    private String tokenFor(String email, RoleName role) {
        UUID userId = UUID.randomUUID();
        User user = new User(email, "hash", "Test " + role, null);
        ReflectionTestUtils.setField(user, "id", userId);
        user.setStatus(UserStatus.ACTIVE);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRoleRepository.findByUserIdAndActiveTrue(userId))
                .thenReturn(List.of(new UserRole(user, role, null)));
        return jwtService.generateToken(userId, email, Set.of(role), null, null, null);
    }
}
