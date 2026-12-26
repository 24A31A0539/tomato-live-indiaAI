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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Manages cryptographically random, single-use, salted SHA-256-hashed 6-digit email OTPs.
 * Plaintext OTPs never touch PostgreSQL, logs, or HTTP responses.
 */
@Service
public class EmailVerificationService {

    public static final String GENERIC_RESEND_MESSAGE =
            "If an unverified account matches this email, a verification code has been sent.";

    private static final int OTP_BOUND = 1_000_000;
    private static final int SALT_BYTE_LENGTH = 16;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final EmailVerificationTokenRepository tokenRepository;
    private final UserRepository userRepository;
    private final EmailResendRateLimiter rateLimiter;
    private final EmailProperties emailProperties;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Autowired
    public EmailVerificationService(
            EmailVerificationTokenRepository tokenRepository,
            UserRepository userRepository,
            EmailResendRateLimiter rateLimiter,
            EmailProperties emailProperties,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager
    ) {
        this(
                tokenRepository,
                userRepository,
                rateLimiter,
                emailProperties,
                eventPublisher,
                new TransactionTemplate(transactionManager),
                Clock.systemUTC()
        );
    }

    EmailVerificationService(
            EmailVerificationTokenRepository tokenRepository,
            UserRepository userRepository,
            EmailResendRateLimiter rateLimiter,
            EmailProperties emailProperties,
            ApplicationEventPublisher eventPublisher,
            Clock clock
    ) {
        this(
                tokenRepository,
                userRepository,
                rateLimiter,
                emailProperties,
                eventPublisher,
                directTransactionTemplate(),
                clock
        );
    }

    private EmailVerificationService(
            EmailVerificationTokenRepository tokenRepository,
            UserRepository userRepository,
            EmailResendRateLimiter rateLimiter,
            EmailProperties emailProperties,
            ApplicationEventPublisher eventPublisher,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.tokenRepository = tokenRepository;
        this.userRepository = userRepository;
        this.rateLimiter = rateLimiter;
        this.emailProperties = emailProperties;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    private static TransactionTemplate directTransactionTemplate() {
        return new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
    }

    /**
     * Must be invoked inside an active transaction (e.g., AuthService.registerCustomer or resend).
     * Revokes any previously active OTPs/tokens, stores only the salted SHA-256 hash, and publishes
     * an AFTER_COMMIT async email delivery event.
     */
    @Transactional
    public void issueTokenAndScheduleEmail(User user) {
        Instant now = Instant.now(clock);
        Instant expiresAt = now.plusSeconds(emailProperties.resolvedOtpTtlSeconds());
        int maxAttempts = emailProperties.resolvedOtpMaxAttempts();

        tokenRepository.revokeActiveTokensForUser(user.getId(), now);

        String otp = generateSixDigitOtp();
        String salt = generateSaltHex();
        String tokenHash = hashOtp(salt, otp);
        tokenRepository.save(EmailVerificationToken.otp(user, salt, tokenHash, now, expiresAt, maxAttempts));

        eventPublisher.publishEvent(new VerificationEmailRequestedEvent(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                otp,
                expiresAt
        ));
    }

    /**
     * Always returns the same generic 202 response for unknown, verified, suspended, or
     * per-email-throttled addresses to prevent account enumeration.
     * Only the client IP quota returns 429 EMAIL_RESEND_RATE_LIMITED.
     */
    @Transactional
    public GenericMessageResponse resendVerification(String rawEmail, String clientIp) {
        Instant now = Instant.now(clock);
        rateLimiter.checkIpAllowed(clientIp, now);

        String normalizedEmail = User.normalizeEmail(rawEmail);
        if (!rateLimiter.checkEmailAllowedSilently(normalizedEmail, now)) {
            return new GenericMessageResponse(GENERIC_RESEND_MESSAGE);
        }

        userRepository.findByEmail(normalizedEmail)
                .filter(u -> u.getStatus() == UserStatus.PENDING_VERIFICATION && !u.isEmailVerified())
                .ifPresent(this::issueTokenAndScheduleEmail);

        return new GenericMessageResponse(GENERIC_RESEND_MESSAGE);
    }

    /**
     * Confirms a 6-digit OTP using pessimistic locking and explicit transaction boundaries
     * so failed attempt counts commit safely before returning an error response.
     */
    public EmailVerificationResponse confirmOtp(String rawEmail, String rawOtp) {
        String normalizedEmail = User.normalizeEmail(rawEmail);
        String trimmedOtp = rawOtp == null ? "" : rawOtp.trim();
        if (normalizedEmail.isBlank() || !trimmedOtp.matches("^\\d{6}$")) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_OTP",
                    "Please enter a valid email address and 6-digit verification code."
            );
        }

        ConfirmOutcome outcome = transactionTemplate.execute((TransactionStatus status) ->
                confirmOtpInTx(normalizedEmail, trimmedOtp));

        if (outcome == null) {
            throw new IllegalStateException("OTP confirmation transaction returned no result.");
        }
        if (outcome.error() != null) {
            throw outcome.error();
        }
        return outcome.response();
    }

    private ConfirmOutcome confirmOtpInTx(String normalizedEmail, String otp) {
        User user = userRepository.findByEmail(normalizedEmail).orElse(null);
        if (user == null) {
            return ConfirmOutcome.fail(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_OTP",
                    "Verification code is invalid or has expired."
            );
        }
        if (user.getStatus() == UserStatus.SUSPENDED) {
            return ConfirmOutcome.fail(
                    HttpStatus.FORBIDDEN,
                    "ACCOUNT_SUSPENDED",
                    "This account has been suspended."
            );
        }
        if (user.getStatus() == UserStatus.ACTIVE && user.isEmailVerified()) {
            return ConfirmOutcome.fail(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_OTP",
                    "Verification code is invalid or has expired."
            );
        }

        List<EmailVerificationToken> rows = tokenRepository.findLatestOtpForUserForUpdate(
                user.getId(), PageRequest.of(0, 1)
        );
        if (rows.isEmpty()) {
            return ConfirmOutcome.fail(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_OTP",
                    "No active verification code was found. Please request a new code."
            );
        }

        EmailVerificationToken token = rows.get(0);
        Instant now = Instant.now(clock);

        if (token.getConsumedAt() != null) {
            return ConfirmOutcome.fail(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_OTP",
                    "This verification code has already been used. Request a new code if needed."
            );
        }
        if (token.getAttemptCount() >= token.getMaxAttempts()) {
            return ConfirmOutcome.fail(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "OTP_MAX_ATTEMPTS_EXCEEDED",
                    "Too many incorrect attempts for this code. Please request a new verification code."
            );
        }
        if (token.getRevokedAt() != null) {
            return ConfirmOutcome.fail(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_OTP",
                    "This verification code is no longer active. Please request a new code."
            );
        }
        if (token.isExpiredAt(now)) {
            return ConfirmOutcome.fail(
                    HttpStatus.BAD_REQUEST,
                    "OTP_EXPIRED",
                    "This verification code has expired. Please request a new code."
            );
        }

        String candidateHash = hashOtp(token.getOtpSalt(), otp);
        boolean matches = MessageDigest.isEqual(
                candidateHash.getBytes(StandardCharsets.UTF_8),
                token.getTokenHash().getBytes(StandardCharsets.UTF_8)
        );

        if (!matches) {
            token.recordIncorrectAttempt(now);
            tokenRepository.saveAndFlush(token);

            int remaining = token.remainingAttempts();
            if (remaining <= 0) {
                return ConfirmOutcome.fail(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "OTP_MAX_ATTEMPTS_EXCEEDED",
                        "Maximum incorrect attempts reached. Please request a new verification code."
                );
            }
            return ConfirmOutcome.fail(
                    HttpStatus.BAD_REQUEST,
                    "INCORRECT_OTP",
                    "Incorrect verification code. " + remaining + (remaining == 1 ? " attempt" : " attempts") + " remaining."
            );
        }

        token.consume(now);
        tokenRepository.saveAndFlush(token);
        tokenRepository.revokeActiveTokensForUser(user.getId(), now);

        // Strictly activates and verifies email ONLY; never modifies user_roles
        user.markActiveAndVerified(now);
        userRepository.saveAndFlush(user);

        return ConfirmOutcome.ok(
                new EmailVerificationResponse(true, user.getStatus(), user.isEmailVerified(), user.getEmailVerifiedAt())
        );
    }

    public static String generateSixDigitOtp() {
        return String.format(Locale.ROOT, "%06d", SECURE_RANDOM.nextInt(OTP_BOUND));
    }

    public static String generateSaltHex() {
        byte[] bytes = new byte[SALT_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public static String hashOtp(String salt, String otp) {
        return sha256Hex(salt + ":" + otp);
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private record ConfirmOutcome(EmailVerificationResponse response, ApiException error) {
        static ConfirmOutcome ok(EmailVerificationResponse response) {
            return new ConfirmOutcome(response, null);
        }

        static ConfirmOutcome fail(HttpStatus status, String code, String message) {
            return new ConfirmOutcome(null, new ApiException(status, code, message));
        }
    }
}
