package com.tomatolive.rider.api;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.common.error.GlobalExceptionHandler;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.domain.VehicleType;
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
import com.tomatolive.rider.api.dto.AdminApproveRiderApplicationResponse;
import com.tomatolive.rider.api.dto.AdminRiderApplicationResponse;
import com.tomatolive.rider.api.dto.RejectRiderApplicationRequest;
import com.tomatolive.rider.api.dto.RiderApplicationResponse;
import com.tomatolive.rider.api.dto.SubmitRiderApplicationRequest;
import com.tomatolive.rider.service.RiderApplicationService;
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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {RiderApplicationController.class, AdminRiderApplicationController.class})
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@TestPropertySource(properties = {
        "app.jwt.secret=rider-app-security-test-secret-at-least-32-bytes",
        "app.jwt.expiration-seconds=3600",
        "app.jwt.issuer=tomato-live"
})
class RiderApplicationSecurityIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;

    @MockBean private RiderApplicationService applicationService;
    @MockBean private UserRepository userRepository;
    @MockBean private UserRoleRepository userRoleRepository;
    @MockBean private CustomerProfileRepository customerProfileRepository;
    @MockBean private RestaurantProfileRepository restaurantProfileRepository;
    @MockBean private RiderProfileRepository riderProfileRepository;

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(post("/api/applications/rider")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vehicleType\":\"BICYCLE\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/admin/applications/riders"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void nonAdminCannotAccessAdminRiderApplicationEndpoints() throws Exception {
        AuthToken customer = tokenFor("cust@example.com", RoleName.CUSTOMER);

        mockMvc.perform(get("/api/admin/applications/riders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/admin/applications/riders/" + UUID.randomUUID() + "/approve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token()))
                .andExpect(status().isForbidden());
    }

    @Test
    void authenticatedUserCanSubmitAndListOwnApplications() throws Exception {
        AuthToken customer = tokenFor("cust@example.com", RoleName.CUSTOMER);
        UUID appId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T10:00:00Z");
        RiderApplicationResponse response = new RiderApplicationResponse(
                appId, customer.userId(), VehicleType.BICYCLE, null, null,
                ApplicationStatus.PENDING_APPROVAL, null, null, null, now, now
        );

        when(applicationService.submitApplication(eq(customer.userId()), any(SubmitRiderApplicationRequest.class)))
                .thenReturn(response);
        when(applicationService.listMyApplications(customer.userId())).thenReturn(List.of(response));

        mockMvc.perform(post("/api/applications/rider")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vehicleType\":\"BICYCLE\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(appId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));

        mockMvc.perform(get("/api/applications/rider/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(appId.toString()));
    }

    @Test
    void adminCanListApproveAndRejectAndRejectValidatesReason() throws Exception {
        AuthToken admin = tokenFor("admin@example.com", RoleName.ADMIN);
        UUID appId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID applicantId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T10:00:00Z");
        AdminRiderApplicationResponse approved = new AdminRiderApplicationResponse(
                appId, applicantId, "Karthik Verma", "karthik@example.com", "+91 90000 00202",
                VehicleType.BIKE, "TS09", "DL-1",
                ApplicationStatus.APPROVED, null, admin.userId(), now, now, now
        );
        AdminRiderApplicationResponse rejected = new AdminRiderApplicationResponse(
                appId, applicantId, "Karthik Verma", "karthik@example.com", null,
                VehicleType.BIKE, "TS09", "DL-1",
                ApplicationStatus.REJECTED, "Invalid DL", admin.userId(), now, now, now
        );

        when(applicationService.listForAdminWithApplicant(ApplicationStatus.PENDING_APPROVAL, 0, 20))
                .thenReturn(new PageResponse<>(List.of(approved), 0, 20, 1, 1));
        when(applicationService.approveApplicationForAdmin(appId, admin.userId()))
                .thenReturn(new AdminApproveRiderApplicationResponse(approved, riderId));
        when(applicationService.rejectApplicationForAdmin(eq(appId), eq(admin.userId()), any(RejectRiderApplicationRequest.class)))
                .thenReturn(rejected);

        mockMvc.perform(get("/api/admin/applications/riders?status=PENDING_APPROVAL")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].applicantName").value("Karthik Verma"))
                .andExpect(jsonPath("$.content[0].applicantEmail").value("karthik@example.com"))
                .andExpect(jsonPath("$.content[0].applicantPhone").value("+91 90000 00202"))
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist())
                .andExpect(jsonPath("$.content[0].password").doesNotExist());

        mockMvc.perform(post("/api/admin/applications/riders/" + appId + "/approve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riderId").value(riderId.toString()))
                .andExpect(jsonPath("$.application.status").value("APPROVED"))
                .andExpect(jsonPath("$.application.applicantName").value("Karthik Verma"));

        mockMvc.perform(post("/api/admin/applications/riders/" + appId + "/reject")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rejectionReason\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(post("/api/admin/applications/riders/" + appId + "/reject")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rejectionReason\":\"Invalid DL\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.applicantEmail").value("karthik@example.com"));
    }

    private AuthToken tokenFor(String email, RoleName role) {
        UUID userId = UUID.randomUUID();
        User user = new User(email, "hash", "Test " + role, null);
        ReflectionTestUtils.setField(user, "id", userId);
        user.setStatus(UserStatus.ACTIVE);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRoleRepository.findByUserIdAndActiveTrue(userId))
                .thenReturn(List.of(new UserRole(user, role, null)));
        String token = jwtService.generateToken(userId, email, Set.of(role), null, null, null);
        return new AuthToken(userId, token);
    }

    private record AuthToken(UUID userId, String token) {}
}
