package com.tomatolive.identity.security;

import com.tomatolive.identity.domain.RoleName;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String TEST_SECRET = "test-secret-key-at-least-32-bytes-long-for-hs256";

    @Test
    void generatesAndVerifiesTokenWithExpectedClaims() {
        JwtService jwtService = new JwtService(new JwtProperties(TEST_SECRET, 3600, "tomato-live"));
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();

        String token = jwtService.generateToken(
                userId, "rider@example.com", Set.of(RoleName.RIDER, RoleName.CUSTOMER), null, null, riderId
        );

        Claims claims = jwtService.parseAndVerify(token);
        assertThat(jwtService.extractUserId(claims)).isEqualTo(userId);
        assertThat(claims.get("email", String.class)).isEqualTo("rider@example.com");
        assertThat(claims.get("riderId", String.class)).isEqualTo(riderId.toString());
        assertThat(claims.get("roles", java.util.List.class)).containsExactly("CUSTOMER", "RIDER");
    }

    @Test
    void rejectsShortSecret() {
        assertThatThrownBy(() -> new JwtService(new JwtProperties("too-short", 3600, "tomato-live")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 UTF-8 bytes");
    }

    @Test
    void rejectsTamperedToken() {
        JwtService jwtService = new JwtService(new JwtProperties(TEST_SECRET, 3600, "tomato-live"));
        String token = jwtService.generateToken(
                UUID.randomUUID(), "a@example.com", Set.of(RoleName.CUSTOMER), null, null, null
        );
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("aa") ? "bb" : "aa");

        assertThatThrownBy(() -> jwtService.parseAndVerify(tampered))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        JwtService issuer = new JwtService(new JwtProperties(TEST_SECRET, 3600, "tomato-live"));
        JwtService verifier = new JwtService(
                new JwtProperties("another-different-secret-key-at-least-32-bytes!", 3600, "tomato-live")
        );
        String token = issuer.generateToken(
                UUID.randomUUID(), "a@example.com", Set.of(RoleName.CUSTOMER), null, null, null
        );

        assertThatThrownBy(() -> verifier.parseAndVerify(token))
                .isInstanceOf(JwtException.class);
    }
}
