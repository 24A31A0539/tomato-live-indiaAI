package com.tomatolive.identity.security;

import com.tomatolive.identity.domain.RoleName;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Set;
import java.util.UUID;

/**
 * Signs and verifies HS256 JWT access tokens.
 * Note: PostgreSQL remains the final authority for user status and active roles on each request.
 */
@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final int MIN_SECRET_BYTES = 32;
    private static final String DEV_PLACEHOLDER_PREFIX = "dev-only-change-this";

    private final SecretKey signingKey;
    private final long expirationSeconds;
    private final String issuer;

    public JwtService(JwtProperties properties) {
        String secret = properties.secret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("JWT_SECRET must be configured and at least 32 UTF-8 bytes long.");
        }
        if (secret.startsWith(DEV_PLACEHOLDER_PREFIX)) {
            log.warn("Using development placeholder JWT_SECRET. Override JWT_SECRET before deploying.");
        }
        if (properties.expirationSeconds() <= 0) {
            throw new IllegalStateException("JWT_EXPIRATION_SECONDS must be positive.");
        }
        this.signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationSeconds = properties.expirationSeconds();
        this.issuer = (properties.issuer() == null || properties.issuer().isBlank())
                ? "tomato-live"
                : properties.issuer();
    }

    public String generateToken(
            UUID userId,
            String email,
            Set<RoleName> roles,
            UUID customerId,
            UUID restaurantId,
            UUID riderId
    ) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(expirationSeconds);

        JwtBuilder builder = Jwts.builder()
                .issuer(issuer)
                .subject(userId.toString())
                .claim("email", email)
                .claim("roles", roles.stream().map(Enum::name).sorted().toList())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey, Jwts.SIG.HS256);

        if (customerId != null) {
            builder.claim("customerId", customerId.toString());
        }
        if (restaurantId != null) {
            builder.claim("restaurantId", restaurantId.toString());
        }
        if (riderId != null) {
            builder.claim("riderId", riderId.toString());
        }

        return builder.compact();
    }

    public Claims parseAndVerify(String token) {
        return Jwts.parser()
                .verifyWith(signingKey)
                .requireIssuer(issuer)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public UUID extractUserId(Claims claims) {
        return UUID.fromString(claims.getSubject());
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }
}
