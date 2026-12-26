package com.tomatolive.order.api;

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
import com.tomatolive.order.service.OrderCancellationService;
import com.tomatolive.order.service.OrderService;
import com.tomatolive.order.service.OrderStatusService;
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

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {OrderController.class, RestaurantOrderController.class})
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@TestPropertySource(properties = {
        "app.jwt.secret=order-status-security-test-secret-32-bytes-ok",
        "app.jwt.expiration-seconds=3600",
        "app.jwt.issuer=tomato-live"
})
class OrderStatusSecurityIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;

    @MockBean private OrderService orderService;
    @MockBean private OrderStatusService orderStatusService;
    @MockBean private OrderCancellationService orderCancellationService;
    @MockBean private UserRepository userRepository;
    @MockBean private UserRoleRepository userRoleRepository;
    @MockBean private CustomerProfileRepository customerProfileRepository;
    @MockBean private RestaurantProfileRepository restaurantProfileRepository;
    @MockBean private RiderProfileRepository riderProfileRepository;

    @Test
    void onlyRestaurantOrRiderCanUpdateStatusAndOnlyRestaurantCanListRestaurantOrders() throws Exception {
        String custToken = tokenFor("c@example.com", RoleName.CUSTOMER);
        String riderToken = tokenFor("r@example.com", RoleName.RIDER);
        String adminToken = tokenFor("a@example.com", RoleName.ADMIN);
        UUID orderId = UUID.randomUUID();

        for (String tok : List.of(custToken, adminToken)) {
            mockMvc.perform(post("/api/orders/" + orderId + "/status")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"ACCEPTED\"}"))
                    .andExpect(status().isForbidden());
        }

        // Rider role passes SecurityConfig on POST /api/orders/{id}/status (ownership checked in service)
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PICKED_UP\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/restaurant/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + custToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/restaurant/orders/" + orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void restaurantCannotAccessCustomerOrderGetEndpoint() throws Exception {
        String restToken = tokenFor("rest@example.com", RoleName.RESTAURANT);
        mockMvc.perform(get("/api/orders/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingOrInvalidStatusReturns400() throws Exception {
        String restToken = tokenFor("rest2@example.com", RoleName.RESTAURANT);
        UUID orderId = UUID.randomUUID();

        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INVALID_VALUE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST_BODY"));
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
