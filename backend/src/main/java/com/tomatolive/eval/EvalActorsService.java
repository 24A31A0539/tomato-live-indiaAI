package com.tomatolive.eval;

import com.tomatolive.eval.dto.EvalActorsRequest;
import com.tomatolive.eval.dto.EvalActorsResponse;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.RiderProfile;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.domain.VehicleType;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.identity.repository.RestaurantProfileRepository;
import com.tomatolive.identity.repository.RiderProfileRepository;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import com.tomatolive.identity.security.JwtService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Provisions real, ACTIVE, email-verified test actors for automated evaluation.
 * Only active when app.eval.enabled (EVAL_MODE_ENABLED) is true.
 */
@Service
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
public class EvalActorsService {

    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final CustomerProfileRepository customerProfileRepository;
    private final RestaurantProfileRepository restaurantProfileRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final SecureRandom secureRandom = new SecureRandom();

    public EvalActorsService(
            UserRepository userRepository,
            UserRoleRepository userRoleRepository,
            CustomerProfileRepository customerProfileRepository,
            RestaurantProfileRepository restaurantProfileRepository,
            RiderProfileRepository riderProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
        this.customerProfileRepository = customerProfileRepository;
        this.restaurantProfileRepository = restaurantProfileRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public EvalActorsResponse createActors(EvalActorsRequest request) {
        Instant now = Instant.now();
        String batchId = UUID.randomUUID().toString().substring(0, 8);
        int riderCapacity = request.resolvedRiderCapacity();
        BigDecimal baseLat = request.near().lat().setScale(6, RoundingMode.HALF_UP);
        BigDecimal baseLng = request.near().lng().setScale(6, RoundingMode.HALF_UP);

        // Hash one strong random password per eval batch so bulk actor creation stays fast
        String batchPasswordHash = passwordEncoder.encode(generateRandomPassword());

        List<EvalActorsResponse.RiderActor> riders = new ArrayList<>(request.riders());
        for (int i = 0; i < request.riders(); i++) {
            String email = "eval-rider-" + batchId + "-" + i + "@eval.tomatolive.local";
            User user = createActiveVerifiedUser(email, batchPasswordHash, "Eval Rider " + (i + 1), now);
            userRoleRepository.save(new UserRole(user, RoleName.RIDER, null));

            RiderProfile profile = new RiderProfile(user, VehicleType.BIKE, riderCapacity);
            profile = riderProfileRepository.save(profile);

            String token = jwtService.generateToken(
                    user.getId(),
                    user.getEmail(),
                    Set.of(RoleName.RIDER),
                    null,
                    null,
                    profile.getId()
            );
            riders.add(new EvalActorsResponse.RiderActor(profile.getId(), token, profile.getMaxCapacity()));
        }

        List<EvalActorsResponse.RestaurantActor> restaurants = new ArrayList<>(request.restaurants());
        for (int i = 0; i < request.restaurants(); i++) {
            String email = "eval-restaurant-" + batchId + "-" + i + "@eval.tomatolive.local";
            User user = createActiveVerifiedUser(email, batchPasswordHash, "Eval Restaurant Owner " + (i + 1), now);
            userRoleRepository.save(new UserRole(user, RoleName.RESTAURANT, null));

            BigDecimal lat = clampCoordinate(baseLat.add(offsetDegrees(i, 0.001)), -90, 90);
            BigDecimal lng = clampCoordinate(baseLng.add(offsetDegrees(i + 1, 0.001)), -180, 180);
            RestaurantProfile profile = new RestaurantProfile(
                    user,
                    "Eval Restaurant " + (i + 1),
                    "Eval Address " + (i + 1),
                    lat,
                    lng
            );
            profile = restaurantProfileRepository.save(profile);

            String token = jwtService.generateToken(
                    user.getId(),
                    user.getEmail(),
                    Set.of(RoleName.RESTAURANT),
                    null,
                    profile.getId(),
                    null
            );
            restaurants.add(new EvalActorsResponse.RestaurantActor(profile.getId(), token));
        }

        List<EvalActorsResponse.CustomerActor> customers = new ArrayList<>(request.customers());
        for (int i = 0; i < request.customers(); i++) {
            String email = "eval-customer-" + batchId + "-" + i + "@eval.tomatolive.local";
            User user = createActiveVerifiedUser(email, batchPasswordHash, "Eval Customer " + (i + 1), now);
            userRoleRepository.save(new UserRole(user, RoleName.CUSTOMER, null));

            BigDecimal lat = clampCoordinate(baseLat.add(offsetDegrees(i, 0.001)), -90, 90);
            BigDecimal lng = clampCoordinate(baseLng.add(offsetDegrees(i + 2, 0.001)), -180, 180);
            CustomerProfile profile = new CustomerProfile(user, "Eval Drop Address " + (i + 1), lat, lng);
            profile = customerProfileRepository.save(profile);

            String token = jwtService.generateToken(
                    user.getId(),
                    user.getEmail(),
                    Set.of(RoleName.CUSTOMER),
                    profile.getId(),
                    null,
                    null
            );
            customers.add(new EvalActorsResponse.CustomerActor(profile.getId(), token));
        }

        return new EvalActorsResponse(riders, restaurants, customers);
    }

    private User createActiveVerifiedUser(String email, String passwordHash, String fullName, Instant now) {
        User user = new User(email, passwordHash, fullName, null);
        user.markActiveAndVerified(now);
        return userRepository.save(user);
    }

    private String generateRandomPassword() {
        byte[] bytes = new byte[24];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private BigDecimal offsetDegrees(int index, double step) {
        int slot = (index % 7) - 3;
        return BigDecimal.valueOf(slot * step).setScale(6, RoundingMode.HALF_UP);
    }

    private BigDecimal clampCoordinate(BigDecimal value, double min, double max) {
        BigDecimal minBd = BigDecimal.valueOf(min).setScale(6, RoundingMode.HALF_UP);
        BigDecimal maxBd = BigDecimal.valueOf(max).setScale(6, RoundingMode.HALF_UP);
        if (value.compareTo(minBd) < 0) {
            return minBd;
        }
        if (value.compareTo(maxBd) > 0) {
            return maxBd;
        }
        return value;
    }
}
