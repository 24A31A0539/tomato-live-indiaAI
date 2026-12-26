package com.tomatolive.support.api;

import com.tomatolive.common.error.GlobalExceptionHandler;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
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
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.support.api.dto.SupportAskResponse;
import com.tomatolive.support.service.SupportChatService;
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

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SupportController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@TestPropertySource(properties = {
        "app.jwt.secret=support-security-integration-test-secret-32-bytes",
        "app.jwt.expiration-seconds=3600",
        "app.jwt.issuer=tomato-live"
})
class SupportSecurityIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;

    @MockBean private SupportChatService supportChatService;
    @MockBean private UserRepository userRepository;
    @MockBean private UserRoleRepository userRoleRepository;
    @MockBean private CustomerProfileRepository customerProfileRepository;
    @MockBean private RestaurantProfileRepository restaurantProfileRepository;
    @MockBean private RiderProfileRepository riderProfileRepository;

    @Test
    void unauthenticatedAndNonCustomerRolesAreRejected() throws Exception {
        String body = "{\"question\":\"Where is my order?\"}";
        mockMvc.perform(post("/api/support/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        for (RoleName role : List.of(RoleName.RESTAURANT, RoleName.RIDER, RoleName.ADMIN)) {
            String tok = tokenFor(role.name().toLowerCase() + "@example.com", role);
            mockMvc.perform(post("/api/support/ask")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isForbidden());
        }

        // SUSPENDED customer rejected directly at JWT filter with 403 ACCOUNT_SUSPENDED
        UUID suspId = UUID.randomUUID();
        User suspended = new User("suspended@example.com", "hash", "Suspended", null);
        ReflectionTestUtils.setField(suspended, "id", suspId);
        suspended.markActiveAndVerified(Instant.now());
        ReflectionTestUtils.setField(suspended, "status", com.tomatolive.identity.domain.UserStatus.SUSPENDED);
        when(userRepository.findById(suspId)).thenReturn(Optional.of(suspended));
        when(userRoleRepository.findByUserIdAndActiveTrue(suspId))
                .thenReturn(List.of(new UserRole(suspended, RoleName.CUSTOMER, null)));
        String suspTok = jwtService.generateToken(suspId, "suspended@example.com", Set.of(RoleName.CUSTOMER), null, null, null);
        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + suspTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
    }

    @Test
    void customerReceivesValidationErrorsAndCustomerSafeResponse() throws Exception {
        String custToken = tokenFor("cust@example.com", RoleName.CUSTOMER);

        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        UUID orderId = UUID.randomUUID();
        when(supportChatService.ask(any(), any())).thenReturn(new SupportAskResponse(
                "Your order is currently READY.",
                orderId,
                OrderStatus.READY,
                PaymentStatus.PAID,
                DispatchStatus.SEARCHING,
                null,
                null,
                null,
                null,
                true,
                "MOCK",
                List.of("get_order_status", "get_rider_tracking"),
                Instant.parse("2026-12-23T10:00:00Z")
        ));

        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Where is my order?\",\"order_id\":\"" + orderId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_status").value("READY"))
                .andExpect(jsonPath("$.provider").value("MOCK"))
                .andExpect(jsonPath("$.delay").doesNotExist())
                .andExpect(content().string(not(containsString("retry_count"))))
                .andExpect(content().string(not(containsString("recommended_action_ops"))));
    }

    private String tokenFor(String email, RoleName role) {
        UUID userId = UUID.randomUUID();
        User user = new User(email, "hash", "Test " + role, null);
        ReflectionTestUtils.setField(user, "id", userId);
        user.markActiveAndVerified(Instant.now());
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRoleRepository.findByUserIdAndActiveTrue(userId))
                .thenReturn(List.of(new UserRole(user, role, null)));
        return jwtService.generateToken(userId, email, Set.of(role), null, null, null);
    }
}
