package com.tomatolive.tracking.api;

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
import com.tomatolive.tracking.service.OrderTrackingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OrderTrackingController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@TestPropertySource(properties = {
        "app.jwt.secret=tracking-security-integration-test-secret-32-bytes",
        "app.jwt.expiration-seconds=3600",
        "app.jwt.issuer=tomato-live"
})
class OrderTrackingSecurityIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;

    @MockBean private OrderTrackingService orderTrackingService;
    @MockBean private UserRepository userRepository;
    @MockBean private UserRoleRepository userRoleRepository;
    @MockBean private CustomerProfileRepository customerProfileRepository;
    @MockBean private RestaurantProfileRepository restaurantProfileRepository;
    @MockBean private RiderProfileRepository riderProfileRepository;

    @Test
    void unauthenticatedAndNonCustomerRolesAreRejected() throws Exception {
        UUID orderId = UUID.randomUUID();
        mockMvc.perform(get("/api/orders/" + orderId + "/track"))
                .andExpect(status().isUnauthorized());

        for (RoleName role : List.of(RoleName.RESTAURANT, RoleName.RIDER, RoleName.ADMIN)) {
            String tok = tokenFor(role.name().toLowerCase() + "@example.com", role);
            mockMvc.perform(get("/api/orders/" + orderId + "/track")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void customerOpensSseStreamWithNoBufferingHeadersAndLastEventId() throws Exception {
        UUID orderId = UUID.randomUUID();
        String custToken = tokenFor("cust@example.com", RoleName.CUSTOMER);

        SseEmitter emitter = new SseEmitter(10_000L);
        emitter.complete();
        when(orderTrackingService.openStream(any(), eq(orderId), eq("1000-0"))).thenReturn(emitter);

        mockMvc.perform(get("/api/orders/" + orderId + "/track")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + custToken)
                        .header(OrderTrackingController.LAST_EVENT_ID_HEADER, "1000-0"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Accel-Buffering", "no"));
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
