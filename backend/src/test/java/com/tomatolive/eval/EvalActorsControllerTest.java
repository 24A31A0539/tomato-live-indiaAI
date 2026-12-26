package com.tomatolive.eval;

import com.tomatolive.common.error.GlobalExceptionHandler;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.User;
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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EvalActorsControllerTest {

    private static final String SAMPLE_REQUEST = """
            {
              "riders": 2,
              "restaurants": 1,
              "customers": 3,
              "near": {
                "lat": 17.385,
                "lng": 78.4867
              },
              "rider_capacity": 2
            }
            """;

    @Nested
    @WebMvcTest(controllers = EvalActorsController.class)
    @Import({
            SecurityConfig.class,
            JwtService.class,
            JwtAuthenticationFilter.class,
            RestAuthenticationEntryPoint.class,
            RestAccessDeniedHandler.class,
            GlobalExceptionHandler.class,
            EvalActorsService.class
    })
    @TestPropertySource(properties = {
            "app.eval.enabled=true",
            "app.jwt.secret=eval-test-jwt-secret-key-at-least-32-bytes-long",
            "app.jwt.expiration-seconds=3600",
            "app.jwt.issuer=tomato-live"
    })
    class WhenEvalEnabled {

        @Autowired
        private MockMvc mockMvc;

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

        @Test
        void returnsExactChallengeContractWithRealIdsAndTokens() throws Exception {
            when(userRepository.save(any(User.class))).thenAnswer(inv -> {
                User u = inv.getArgument(0);
                ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
                return u;
            });
            when(riderProfileRepository.save(any(RiderProfile.class))).thenAnswer(inv -> {
                RiderProfile p = inv.getArgument(0);
                ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
                return p;
            });
            when(restaurantProfileRepository.save(any(RestaurantProfile.class))).thenAnswer(inv -> {
                RestaurantProfile p = inv.getArgument(0);
                ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
                return p;
            });
            when(customerProfileRepository.save(any(CustomerProfile.class))).thenAnswer(inv -> {
                CustomerProfile p = inv.getArgument(0);
                ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
                return p;
            });

            mockMvc.perform(post("/api/eval/actors")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(SAMPLE_REQUEST))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.riders.length()").value(2))
                    .andExpect(jsonPath("$.riders[0].id").isNotEmpty())
                    .andExpect(jsonPath("$.riders[0].token").isNotEmpty())
                    .andExpect(jsonPath("$.riders[0].capacity").value(2))
                    .andExpect(jsonPath("$.restaurants.length()").value(1))
                    .andExpect(jsonPath("$.restaurants[0].id").isNotEmpty())
                    .andExpect(jsonPath("$.restaurants[0].token").isNotEmpty())
                    .andExpect(jsonPath("$.customers.length()").value(3))
                    .andExpect(jsonPath("$.customers[0].id").isNotEmpty())
                    .andExpect(jsonPath("$.customers[0].token").isNotEmpty());
        }
    }

    @Nested
    @WebMvcTest(controllers = EvalActorsController.class)
    @Import({
            SecurityConfig.class,
            JwtService.class,
            JwtAuthenticationFilter.class,
            RestAuthenticationEntryPoint.class,
            RestAccessDeniedHandler.class,
            GlobalExceptionHandler.class
    })
    @TestPropertySource(properties = {
            "app.eval.enabled=false",
            "app.jwt.secret=eval-test-jwt-secret-key-at-least-32-bytes-long",
            "app.jwt.expiration-seconds=3600",
            "app.jwt.issuer=tomato-live"
    })
    class WhenEvalDisabled {

        @Autowired
        private MockMvc mockMvc;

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

        @Test
        void returns404WhenFlagDisabled() throws Exception {
            mockMvc.perform(post("/api/eval/actors")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(SAMPLE_REQUEST))
                    .andExpect(status().isNotFound());
        }
    }
}
