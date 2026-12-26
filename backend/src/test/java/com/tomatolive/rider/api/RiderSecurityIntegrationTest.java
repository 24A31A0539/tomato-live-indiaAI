package com.tomatolive.rider.api;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.common.error.GlobalExceptionHandler;
import com.tomatolive.dispatch.service.DispatchTransactionalService;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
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
import com.tomatolive.order.service.OrderStatusService;
import com.tomatolive.rider.api.dto.RiderOffersResponse;
import com.tomatolive.rider.api.dto.RiderProfileResponse;
import com.tomatolive.rider.service.RiderLocationService;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = RiderController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@TestPropertySource(properties = {
        "app.jwt.secret=rider-security-integration-test-secret-32-bytes",
        "app.jwt.expiration-seconds=3600",
        "app.jwt.issuer=tomato-live"
})
class RiderSecurityIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;

    @MockBean private RiderLocationService riderLocationService;
    @MockBean private DispatchTransactionalService dispatchTransactionalService;
    @MockBean private OrderStatusService orderStatusService;
    @MockBean private UserRepository userRepository;
    @MockBean private UserRoleRepository userRoleRepository;
    @MockBean private CustomerProfileRepository customerProfileRepository;
    @MockBean private RestaurantProfileRepository restaurantProfileRepository;
    @MockBean private RiderProfileRepository riderProfileRepository;

    @Test
    void offersEndpointReturnsExactOfficialContractJson() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String token = tokenFor("rider@example.com", RoleName.RIDER, riderId);

        when(dispatchTransactionalService.getActiveOffersForRider(any(), eq(riderId)))
                .thenReturn(new RiderOffersResponse(List.of(
                        new RiderOffersResponse.OfferEntry(offerId, orderId)
                )));

        String expectedJson = "{\"offers\":[{\"offer_id\":\"" + offerId + "\",\"order_id\":\"" + orderId + "\"}]}";
        mockMvc.perform(get("/api/riders/" + riderId + "/offers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().json(expectedJson, true));
    }

    @Test
    void unauthenticatedAndCustomerRequestsAreRejected() throws Exception {
        UUID riderId = UUID.randomUUID();
        mockMvc.perform(get("/api/riders/" + riderId + "/offers"))
                .andExpect(status().isUnauthorized());

        String custToken = tokenFor("cust@example.com", RoleName.CUSTOMER, null);
        mockMvc.perform(post("/api/riders/" + riderId + "/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lat\":17.385,\"lng\":78.4867}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/riders/" + riderId + "/profile"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/riders/" + riderId + "/offline"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/riders/" + riderId + "/orders"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/riders/" + riderId + "/profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + custToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/riders/" + riderId + "/offline")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + custToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/riders/" + riderId + "/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + custToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void riderCanReadProfileOrdersAndGoOffline() throws Exception {
        UUID riderId = UUID.randomUUID();
        String riderToken = tokenFor("rider2@example.com", RoleName.RIDER, riderId);

        RiderProfileResponse profileRes = new RiderProfileResponse(
                riderId, VehicleType.SCOOTER, "TS09AB1234", true,
                Instant.now(), null, null, 1, 0, 0
        );
        when(riderLocationService.getProfile(any(), eq(riderId))).thenReturn(profileRes);
        when(riderLocationService.goOffline(any(), eq(riderId))).thenReturn(new RiderProfileResponse(
                riderId, VehicleType.SCOOTER, "TS09AB1234", false,
                profileRes.lastLocationAt(), null, null, 1, 0, 0
        ));
        when(orderStatusService.listRiderOrders(any(), eq(riderId), any(), eq(0), eq(20)))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        mockMvc.perform(get("/api/riders/" + riderId + "/profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riderId").value(riderId.toString()))
                .andExpect(jsonPath("$.online").value(true));

        mockMvc.perform(post("/api/riders/" + riderId + "/offline")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.online").value(false));

        mockMvc.perform(get("/api/riders/" + riderId + "/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    private String tokenFor(String email, RoleName role, UUID riderId) {
        UUID userId = UUID.randomUUID();
        User user = new User(email, "hash", "Test " + role, null);
        ReflectionTestUtils.setField(user, "id", userId);
        user.markActiveAndVerified(Instant.now());
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRoleRepository.findByUserIdAndActiveTrue(userId))
                .thenReturn(List.of(new UserRole(user, role, null)));
        return jwtService.generateToken(userId, email, Set.of(role), null, null, riderId);
    }
}
