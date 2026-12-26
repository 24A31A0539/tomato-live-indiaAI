package com.tomatolive.identity.bootstrap;

import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Provisions the very first ADMIN account from environment variables only when
 * zero ADMIN role rows exist in the database (even inactive/suspended ones count).
 * Never promotes an existing non-admin account and never logs the password.
 */
@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final AdminBootstrapProperties properties;
    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final PasswordEncoder passwordEncoder;
    private final Validator validator;

    public AdminBootstrapRunner(
            AdminBootstrapProperties properties,
            UserRepository userRepository,
            UserRoleRepository userRoleRepository,
            PasswordEncoder passwordEncoder,
            Validator validator
    ) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
        this.passwordEncoder = passwordEncoder;
        this.validator = validator;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String rawEmail = properties.email();
        String rawPassword = properties.password();

        if (rawEmail == null || rawEmail.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            log.info("Admin bootstrap skipped: BOOTSTRAP_ADMIN_EMAIL or BOOTSTRAP_ADMIN_PASSWORD not configured.");
            return;
        }

        // Check ALL ADMIN role rows (including inactive or suspended admins)
        if (userRoleRepository.existsByRole(RoleName.ADMIN)) {
            log.info("Admin bootstrap skipped: an ADMIN account already exists.");
            return;
        }

        String normalizedEmail = User.normalizeEmail(rawEmail);
        var emailCheck = new EmailHolder(normalizedEmail);
        if (!validator.validate(emailCheck).isEmpty()) {
            throw new IllegalStateException("Admin bootstrap failed: BOOTSTRAP_ADMIN_EMAIL is not a valid email address.");
        }

        if (rawPassword.length() < 8) {
            throw new IllegalStateException("Admin bootstrap failed: BOOTSTRAP_ADMIN_PASSWORD must be at least 8 characters.");
        }

        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new IllegalStateException(
                    "Admin bootstrap failed: email '" + normalizedEmail
                            + "' already belongs to a non-admin account. Refusing to promote it."
            );
        }

        String fullName = (properties.fullName() == null || properties.fullName().isBlank())
                ? "Tomato Live Admin"
                : properties.fullName().trim();

        User admin = new User(normalizedEmail, passwordEncoder.encode(rawPassword), fullName, null);
        admin.markActiveAndVerified(Instant.now());
        admin = userRepository.save(admin);

        UserRole adminRole = new UserRole(admin, RoleName.ADMIN, null);
        userRoleRepository.save(adminRole);

        log.info("Initial ADMIN account provisioned for email '{}'.", normalizedEmail);
    }

    private record EmailHolder(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Email String email) {
    }
}
