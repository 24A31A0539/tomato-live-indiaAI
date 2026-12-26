package com.tomatolive.identity.bootstrap;

import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserRole;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.repository.UserRoleRepository;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminBootstrapRunnerTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private UserRoleRepository userRoleRepository;

    private PasswordEncoder passwordEncoder;
    private Validator validator;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void createsFirstAdminWhenNoAdminExists() {
        AdminBootstrapProperties props = new AdminBootstrapProperties(
                "Admin@TomatoLive.com", "AdminPass123!", "Primary Admin"
        );
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                props, userRepository, userRoleRepository, passwordEncoder, validator
        );

        when(userRoleRepository.existsByRole(RoleName.ADMIN)).thenReturn(false);
        when(userRepository.existsByEmail("admin@tomatolive.com")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        runner.run(null);

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User admin = userCaptor.getValue();
        assertThat(admin.getEmail()).isEqualTo("admin@tomatolive.com");
        assertThat(admin.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(admin.isEmailVerified()).isTrue();
        assertThat(passwordEncoder.matches("AdminPass123!", admin.getPasswordHash())).isTrue();

        ArgumentCaptor<UserRole> roleCaptor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleRepository).save(roleCaptor.capture());
        assertThat(roleCaptor.getValue().getRole()).isEqualTo(RoleName.ADMIN);
        assertThat(roleCaptor.getValue().isActive()).isTrue();
    }

    @Test
    void skipsWhenAnyAdminAlreadyExistsEvenIfInactiveOrSuspended() {
        AdminBootstrapProperties props = new AdminBootstrapProperties(
                "second-admin@tomatolive.com", "AdminPass123!", "Second Admin"
        );
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                props, userRepository, userRoleRepository, passwordEncoder, validator
        );

        when(userRoleRepository.existsByRole(RoleName.ADMIN)).thenReturn(true);

        runner.run(null);

        verify(userRepository, never()).save(any());
        verify(userRoleRepository, never()).save(any());
    }

    @Test
    void failsLoudlyWhenEmailBelongsToNonAdminAccount() {
        AdminBootstrapProperties props = new AdminBootstrapProperties(
                "customer@tomatolive.com", "AdminPass123!", "Attempted Promo"
        );
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                props, userRepository, userRoleRepository, passwordEncoder, validator
        );

        when(userRoleRepository.existsByRole(RoleName.ADMIN)).thenReturn(false);
        when(userRepository.existsByEmail("customer@tomatolive.com")).thenReturn(true);

        assertThatThrownBy(() -> runner.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Refusing to promote");

        verify(userRepository, never()).save(any());
        verify(userRoleRepository, never()).save(any());
    }

    @Test
    void skipsWhenEnvVarsBlank() {
        AdminBootstrapProperties props = new AdminBootstrapProperties("", "", "Admin");
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                props, userRepository, userRoleRepository, passwordEncoder, validator
        );

        runner.run(null);

        verify(userRoleRepository, never()).existsByRole(any());
        verify(userRepository, never()).save(any());
    }
}
