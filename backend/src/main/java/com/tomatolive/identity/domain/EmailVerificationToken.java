package com.tomatolive.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Stores ONLY the salted SHA-256 hex hash of a single-use email verification token/OTP.
 * Plaintext OTPs and tokens are never persisted in PostgreSQL.
 */
@Entity
@Table(name = "email_verification_tokens")
public class EmailVerificationToken {

    public static final String TYPE_LINK = "LINK";
    public static final String TYPE_OTP = "OTP";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "token_hash", nullable = false, unique = true, length = 64, columnDefinition = "bpchar(64)")
    private String tokenHash;

    @Column(name = "verification_type", nullable = false, length = 16)
    private String verificationType = TYPE_OTP;

    @Column(name = "otp_salt", length = 64)
    private String otpSalt;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 5;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected EmailVerificationToken() {
    }

    public EmailVerificationToken(User user, String tokenHash, Instant createdAt, Instant expiresAt) {
        this.user = user;
        this.tokenHash = tokenHash;
        this.verificationType = TYPE_LINK;
        this.otpSalt = null;
        this.attemptCount = 0;
        this.maxAttempts = 5;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    private EmailVerificationToken(
            User user,
            String otpSalt,
            String tokenHash,
            Instant createdAt,
            Instant expiresAt,
            int maxAttempts
    ) {
        this.user = user;
        this.verificationType = TYPE_OTP;
        this.otpSalt = otpSalt;
        this.tokenHash = tokenHash;
        this.attemptCount = 0;
        this.maxAttempts = maxAttempts;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public static EmailVerificationToken otp(
            User user,
            String otpSalt,
            String tokenHash,
            Instant createdAt,
            Instant expiresAt,
            int maxAttempts
    ) {
        return new EmailVerificationToken(user, otpSalt, tokenHash, createdAt, expiresAt, maxAttempts);
    }

    public boolean isUsableAt(Instant now) {
        return consumedAt == null && revokedAt == null && expiresAt.isAfter(now) && attemptCount < maxAttempts;
    }

    public boolean isExpiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }

    public void recordIncorrectAttempt(Instant now) {
        if (this.attemptCount < this.maxAttempts) {
            this.attemptCount += 1;
        }
        if (this.attemptCount >= this.maxAttempts && this.revokedAt == null && this.consumedAt == null) {
            this.revokedAt = now;
        }
    }

    public int remainingAttempts() {
        return Math.max(0, maxAttempts - attemptCount);
    }

    public void consume(Instant now) {
        this.consumedAt = now;
    }

    public void revoke(Instant now) {
        if (this.revokedAt == null && this.consumedAt == null) {
            this.revokedAt = now;
        }
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public User getUser() { return user; }
    public String getTokenHash() { return tokenHash; }
    public String getVerificationType() { return verificationType; }
    public String getOtpSalt() { return otpSalt; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getConsumedAt() { return consumedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
