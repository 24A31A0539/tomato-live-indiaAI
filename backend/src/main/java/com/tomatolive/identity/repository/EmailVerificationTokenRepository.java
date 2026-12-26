package com.tomatolive.identity.repository;

import com.tomatolive.identity.domain.EmailVerificationToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM EmailVerificationToken t JOIN FETCH t.user WHERE t.tokenHash = :tokenHash")
    Optional<EmailVerificationToken> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT t FROM EmailVerificationToken t
             WHERE t.user.id = :userId
               AND t.verificationType = 'OTP'
             ORDER BY t.createdAt DESC
            """)
    List<EmailVerificationToken> findLatestOtpForUserForUpdate(@Param("userId") UUID userId, Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE EmailVerificationToken t
               SET t.revokedAt = :now
             WHERE t.user.id = :userId
               AND t.consumedAt IS NULL
               AND t.revokedAt IS NULL
            """)
    int revokeActiveTokensForUser(@Param("userId") UUID userId, @Param("now") Instant now);
}
