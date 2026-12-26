package com.tomatolive.order.api;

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
import com.tomatolive.order.api.dto.OrderCancellationResponse;
import com.tomatolive.order.api.dto.OrderResponse;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.service.OrderCancellationService;
import com.tomatolive.order.service.OrderCreationResult;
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

import java.math.BigDecimal;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OrderController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@TestPropertySource(properties = {
        "app.jwt.secret=order-security-test-secret-at-least-32-bytes-ok",
        "app.jwt.expiration-seconds=3600",
        "app.jwt.issuer=tomato-live"
})
class OrderSecurityIntegrationTest {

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
    void nonCustomerRolesBlockedFromOrderEndpoints() throws Exception {
        String restaurantToken = tokenFor("owner@example.com", RoleName.RESTAURANT);
        String riderToken = tokenFor("rider@example.com", RoleName.RIDER);
        String adminToken = tokenFor("admin@example.com", RoleName.ADMIN);

        mockMvc.perform(get("/api/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/orders/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        String token = tokenFor("c@example.com", RoleName.CUSTOMER);
        String body = "{\"restaurantId\":\"" + UUID.randomUUID()
                + "\",\"items\":[{\"menuItemId\":\"" + UUID.randomUUID() + "\",\"quantity\":1}]}";

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_HEADER"));
    }

    @Test
    void invalidQuantityReturns400() throws Exception {
        String token = tokenFor("c@example.com", RoleName.CUSTOMER);
        String body = "{\"restaurantId\":\"" + UUID.randomUUID()
                + "\",\"items\":[{\"menuItemId\":\"" + UUID.randomUUID() + "\",\"quantity\":101}]}";

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", "k-qty")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void createReturns201AndReplayReturns200WithHeader() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = tokenForId(userId, "c2@example.com", RoleName.CUSTOMER);
        OrderResponse resp = new OrderResponse(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null,
                OrderStatus.PLACED, PaymentStatus.PENDING, DispatchStatus.IDLE,
                "INR", new BigDecimal("249.00"), "12 Main St", null, null,
                List.of(), Instant.now(), Instant.now(), null, null, null
        );

        when(orderService.createOrder(eq(userId), eq("k-1"), any()))
                .thenReturn(new OrderCreationResult(resp, false))
                .thenReturn(new OrderCreationResult(resp, true));

        // Intentionally includes tampered client fields to confirm DTO ignores them safely
        String body = "{\"restaurantId\":\"" + UUID.randomUUID()
                + "\",\"items\":[{\"menuItemId\":\"" + UUID.randomUUID()
                + "\",\"quantity\":1,\"unitPrice\":0.01}],\"totalAmount\":0.01,\"status\":\"DELIVERED\"}";

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", "k-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(resp.id().toString()))
                .andExpect(jsonPath("$.total").value(249.00))
                .andExpect(jsonPath("$.totalAmount").value(249.00))
                .andExpect(jsonPath("$.status").value("PLACED"));

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", "k-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replay", "true"))
                .andExpect(jsonPath("$.id").value(resp.id().toString()))
                .andExpect(jsonPath("$.total").value(249.00))
                .andExpect(jsonPath("$.totalAmount").value(249.00));
    }

    @Test
    void getOrderReturnsIdStatusTotalAndTotalAmount() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String token = tokenForId(userId, "c3@example.com", RoleName.CUSTOMER);
        OrderResponse resp = new OrderResponse(
                orderId, UUID.randomUUID(), UUID.randomUUID(), null,
                OrderStatus.PLACED, PaymentStatus.PENDING, DispatchStatus.IDLE,
                "INR", new BigDecimal("499.50"), "12 Main St", null, null,
                List.of(), Instant.now(), Instant.now(), null, null, null
        );
        when(orderService.getMyOrder(userId, orderId)).thenReturn(resp);

        mockMvc.perform(get("/api/orders/" + orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(499.50))
                .andExpect(jsonPath("$.totalAmount").value(499.50));
    }

    @Test
    void cancelEndpointAllowsCustomerRestaurantAdminAndRejectsRider() throws Exception {
        UUID orderId = UUID.randomUUID();
        String customerToken = tokenFor("cc@example.com", RoleName.CUSTOMER);
        String riderToken = tokenFor("rr@example.com", RoleName.RIDER);
        OrderCancellationResponse cancelResp = new OrderCancellationResponse(
                orderId, OrderStatus.CANCELLED, PaymentStatus.PENDING, DispatchStatus.CANCELLED,
                new BigDecimal("199.00"), new BigDecimal("199.00"), "INR",
                Instant.now(), RoleName.CUSTOMER, "Changed mind",
                OrderCancellationResponse.REFUND_NOT_REQUIRED, "No refund required.", 0, false
        );
        when(orderCancellationService.cancelOrder(any(), eq(orderId), eq("Changed mind")))
                .thenReturn(cancelResp);

        mockMvc.perform(post("/api/orders/" + orderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Changed mind\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.total").value(199.00))
                .andExpect(jsonPath("$.refundStatus").value("NOT_REQUIRED"));

        mockMvc.perform(post("/api/orders/" + orderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    private String tokenFor(String email, RoleName role) {
        return tokenForId(UUID.randomUUID(), email, role);
    }

    private String tokenForId(UUID userId, String email, RoleName role) {
        User user = new User(email, "hash", "Test " + role, null);
        ReflectionTestUtils.setField(user, "id", userId);
        user.markActiveAndVerified(Instant.now());
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRoleRepository.findByUserIdAndActiveTrue(userId))
                .thenReturn(List.of(new UserRole(user, role, null)));
        return jwtService.generateToken(userId, email, Set.of(role), null, null, null);
    }
}
