package com.tomatolive.identity.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.api.dto.EmailVerificationResponse;
import com.tomatolive.identity.api.dto.GenericMessageResponse;
import com.tomatolive.identity.config.EmailProperties;
import com.tomatolive.identity.domain.EmailVerificationToken;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.event.VerificationEmailRequestedEvent;
import com.tomatolive.identity.repository.EmailVerificationTokenRepository;
import com.tomatolive.identity.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmailVerificationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    @Mock private EmailVerificationTokenRepository tokenRepository;
    @Mock private UserRepository userRepository;
    @Mock private EmailResendRateLimiter rateLimiter;
    @Mock private ApplicationEventPublisher eventPublisher;

    private EmailVerificationService service;

    @BeforeEach
    void setUp() {
        EmailProperties props = new EmailProperties(
                "DISABLED",
                1800L,
                300L,
                5,
                "http://localhost:8081",
                new EmailProperties.BrevoProperties("https://api.brevo.com", "", "", "Tomato Live", 3000, 8000),
                new EmailProperties.ResendRateLimitProperties(10, 3, 900)
        );
        service = new EmailVerificationService(
                tokenRepository,
                userRepository,
                rateLimiter,
                props,
                eventPublisher,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void issueOtpStoresSaltedSha256HashFiveMinuteExpiryRevokesPreviousAndPublishesEvent() {
        User user = pendingUser(UUID.randomUUID(), "alice@example.com");
        when(tokenRepository.save(any(EmailVerificationToken.class))).thenAnswer(inv -> inv.getArgument(0));

        service.issueTokenAndScheduleEmail(user);

        verify(tokenRepository).revokeActiveTokensForUser(user.getId(), NOW);

        ArgumentCaptor<EmailVerificationToken> tokenCaptor = ArgumentCaptor.forClass(EmailVerificationToken.class);
        verify(tokenRepository).save(tokenCaptor.capture());

        ArgumentCaptor<VerificationEmailRequestedEvent> eventCaptor =
                ArgumentCaptor.forClass(VerificationEmailRequestedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());

        VerificationEmailRequestedEvent event = eventCaptor.getValue();
        EmailVerificationToken saved = tokenCaptor.getValue();

        assertThat(event.otp()).matches("^\\d{6}$");
        assertThat(saved.getVerificationType()).isEqualTo(EmailVerificationToken.TYPE_OTP);
        assertThat(saved.getOtpSalt()).hasSize(32);
        assertThat(saved.getTokenHash()).isEqualTo(EmailVerificationService.hashOtp(saved.getOtpSalt(), event.otp()));
        assertThat(saved.getTokenHash()).hasSize(64);
        assertThat(saved.getTokenHash()).isNotEqualTo(event.otp());
        assertThat(saved.getExpiresAt()).isEqualTo(NOW.plusSeconds(300L));
        assertThat(saved.getMaxAttempts()).isEqualTo(5);
        assertThat(event.toString()).doesNotContain(event.otp()).doesNotContain("alice@example.com");
    }

    @Test
    void confirmValidOtpActivatesUserAndRevokesSiblingsWithoutTouchingRoles() {
        User user = pendingUser(UUID.randomUUID(), "bob@example.com");
        String otp = "482916";
        String salt = EmailVerificationService.generateSaltHex();
        String hash = EmailVerificationService.hashOtp(salt, otp);
        EmailVerificationToken record = EmailVerificationToken.otp(
                user, salt, hash, NOW.minusSeconds(30), NOW.plusSeconds(270), 5
        );

        when(userRepository.findByEmail("bob@example.com")).thenReturn(Optional.of(user));
        when(tokenRepository.findLatestOtpForUserForUpdate(user.getId(), PageRequest.of(0, 1)))
                .thenReturn(List.of(record));
        when(tokenRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        EmailVerificationResponse response = service.confirmOtp("  Bob@Example.com ", otp);

        assertThat(response.verified()).isTrue();
        assertThat(response.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(response.emailVerified()).isTrue();
        assertThat(response.emailVerifiedAt()).isEqualTo(NOW);
        assertThat(record.getConsumedAt()).isEqualTo(NOW);
        verify(tokenRepository).revokeActiveTokensForUser(user.getId(), NOW);
    }

    @Test
    void incorrectOtpIncrementsAttemptsAndLocksAfterFiveIncorrectTries() {
        User user = pendingUser(UUID.randomUUID(), "retry@example.com");
        String realOtp = "123456";
        String salt = EmailVerificationService.generateSaltHex();
        EmailVerificationToken record = EmailVerificationToken.otp(
                user, salt, EmailVerificationService.hashOtp(salt, realOtp), NOW.minusSeconds(20), NOW.plusSeconds(280), 5
        );

        when(userRepository.findByEmail("retry@example.com")).thenReturn(Optional.of(user));
        when(tokenRepository.findLatestOtpForUserForUpdate(user.getId(), PageRequest.of(0, 1)))
                .thenReturn(List.of(record));
        when(tokenRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        for (int attempt = 1; attempt <= 4; attempt++) {
            final int expectedRemaining = 5 - attempt;
            assertThatThrownBy(() -> service.confirmOtp("retry@example.com", "000000"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> {
                        ApiException a = (ApiException) ex;
                        assertThat(a.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(a.getCode()).isEqualTo("INCORRECT_OTP");
                        assertThat(a.getMessage()).contains(String.valueOf(expectedRemaining));
                    });
        }

        // 5th wrong attempt locks/revokes the OTP
        assertThatThrownBy(() -> service.confirmOtp("retry@example.com", "000000"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(a.getCode()).isEqualTo("OTP_MAX_ATTEMPTS_EXCEEDED");
                });
        assertThat(record.getAttemptCount()).isEqualTo(5);
        assertThat(record.getRevokedAt()).isEqualTo(NOW);

        // Even submitting the real OTP after 5 wrong tries must fail
        assertThatThrownBy(() -> service.confirmOtp("retry@example.com", realOtp))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("OTP_MAX_ATTEMPTS_EXCEEDED"));
    }

    @Test
    void confirmRejectsMalformedExpiredConsumedRevokedAndAlreadyVerified() {
        assertThatThrownBy(() -> service.confirmOtp("a@b.com", "12345"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("INVALID_OTP"));

        when(userRepository.findByEmail("unknown@example.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirmOtp("unknown@example.com", "123456"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("INVALID_OTP"));

        User user = pendingUser(UUID.randomUUID(), "c@example.com");
        String otp = "654321";
        String salt = EmailVerificationService.generateSaltHex();
        String hash = EmailVerificationService.hashOtp(salt, otp);

        EmailVerificationToken expired = EmailVerificationToken.otp(
                user, salt, hash, NOW.minusSeconds(301), NOW.minusSeconds(1), 5
        );
        when(userRepository.findByEmail("c@example.com")).thenReturn(Optional.of(user));
        when(tokenRepository.findLatestOtpForUserForUpdate(user.getId(), PageRequest.of(0, 1)))
                .thenReturn(List.of(expired));
        assertThatThrownBy(() -> service.confirmOtp("c@example.com", otp))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("OTP_EXPIRED"));

        EmailVerificationToken consumed = EmailVerificationToken.otp(
                user, salt, hash, NOW.minusSeconds(60), NOW.plusSeconds(240), 5
        );
        consumed.consume(NOW.minusSeconds(10));
        when(tokenRepository.findLatestOtpForUserForUpdate(user.getId(), PageRequest.of(0, 1)))
                .thenReturn(List.of(consumed));
        assertThatThrownBy(() -> service.confirmOtp("c@example.com", otp))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("INVALID_OTP"));

        EmailVerificationToken revoked = EmailVerificationToken.otp(
                user, salt, hash, NOW.minusSeconds(60), NOW.plusSeconds(240), 5
        );
        revoked.revoke(NOW.minusSeconds(10));
        when(tokenRepository.findLatestOtpForUserForUpdate(user.getId(), PageRequest.of(0, 1)))
                .thenReturn(List.of(revoked));
        assertThatThrownBy(() -> service.confirmOtp("c@example.com", otp))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("INVALID_OTP"));
    }

    @Test
    void confirmRejectsSuspendedUserWith403() {
        User suspended = pendingUser(UUID.randomUUID(), "sus@example.com");
        suspended.setStatus(UserStatus.SUSPENDED);
        when(userRepository.findByEmail("sus@example.com")).thenReturn(Optional.of(suspended));

        assertThatThrownBy(() -> service.confirmOtp("sus@example.com", "123456"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(a.getCode()).isEqualTo("ACCOUNT_SUSPENDED");
                });
    }

    @Test
    void resendReturnsIdenticalGenericMessageForUnknownVerifiedSuspendedAndEmailThrottled() {
        when(rateLimiter.checkEmailAllowedSilently(any(), eq(NOW))).thenReturn(true);
        when(userRepository.findByEmail("unknown@example.com")).thenReturn(Optional.empty());

        User verified = pendingUser(UUID.randomUUID(), "verified@example.com");
        verified.markActiveAndVerified(NOW.minusSeconds(60));
        when(userRepository.findByEmail("verified@example.com")).thenReturn(Optional.of(verified));

        User suspended = pendingUser(UUID.randomUUID(), "suspended@example.com");
        suspended.setStatus(UserStatus.SUSPENDED);
        when(userRepository.findByEmail("suspended@example.com")).thenReturn(Optional.of(suspended));

        GenericMessageResponse r1 = service.resendVerification("Unknown@Example.com", "1.2.3.4");
        GenericMessageResponse r2 = service.resendVerification("verified@example.com", "1.2.3.4");
        GenericMessageResponse r3 = service.resendVerification("suspended@example.com", "1.2.3.4");

        when(rateLimiter.checkEmailAllowedSilently("throttled@example.com", NOW)).thenReturn(false);
        GenericMessageResponse r4 = service.resendVerification("throttled@example.com", "1.2.3.4");

        assertThat(r1.message()).isEqualTo(EmailVerificationService.GENERIC_RESEND_MESSAGE);
        assertThat(r2).isEqualTo(r1);
        assertThat(r3).isEqualTo(r1);
        assertThat(r4).isEqualTo(r1);
        verify(tokenRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void resendPropagatesIpRateLimit429() {
        doThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "EMAIL_RESEND_RATE_LIMITED", "Too many requests"))
                .when(rateLimiter).checkIpAllowed("5.6.7.8", NOW);

        assertThatThrownBy(() -> service.resendVerification("alice@example.com", "5.6.7.8"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(a.getCode()).isEqualTo("EMAIL_RESEND_RATE_LIMITED");
                });
        verify(userRepository, never()).findByEmail(any());
    }

    private User pendingUser(UUID id, String email) {
        User u = new User(email, "hash", "Test User", null);
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }
}
