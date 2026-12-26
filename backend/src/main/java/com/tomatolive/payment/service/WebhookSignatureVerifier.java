package com.tomatolive.payment.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.payment.config.PaymentWebhookProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Verifies payment webhook signatures matching:
 *   Header: X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256>
 *   Signed bytes: <t>.<raw body>
 * Secret is loaded exclusively from environment configuration.
 */
@Service
public class WebhookSignatureVerifier {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int HEX_SHA256_LENGTH = 64;

    private final byte[] secretBytes;
    private final long maxAgeSeconds;

    public WebhookSignatureVerifier(PaymentWebhookProperties properties) {
        if (properties.secret() == null || properties.secret().isBlank()) {
            throw new IllegalStateException("PAYMENT_WEBHOOK_SECRET must be configured.");
        }
        if (properties.maxAgeSeconds() < 0) {
            throw new IllegalStateException("PAYMENT_WEBHOOK_MAX_AGE_SECONDS must be >= 0.");
        }
        this.secretBytes = properties.secret().getBytes(StandardCharsets.UTF_8);
        this.maxAgeSeconds = properties.maxAgeSeconds();
    }

    public long verifyAndExtractTimestamp(String signatureHeader, byte[] rawBody) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw invalidSignature("Missing X-Signature header.");
        }
        if (rawBody == null) {
            throw invalidSignature("Missing webhook body.");
        }

        String timestampPart = null;
        String v1Part = null;

        for (String segment : signatureHeader.split(",")) {
            String trimmed = segment.trim();
            int eq = trimmed.indexOf('=');
            if (eq <= 0 || eq == trimmed.length() - 1) {
                continue;
            }
            String key = trimmed.substring(0, eq).trim();
            String value = trimmed.substring(eq + 1).trim();
            if ("t".equals(key)) {
                timestampPart = value;
            } else if ("v1".equals(key)) {
                v1Part = value;
            }
        }

        if (timestampPart == null || v1Part == null) {
            throw invalidSignature("Malformed X-Signature header. Expected t=<unix seconds>,v1=<hex>.");
        }

        if (!timestampPart.chars().allMatch(Character::isDigit)) {
            throw invalidSignature("Invalid webhook signature timestamp.");
        }

        final long unixSeconds;
        try {
            unixSeconds = Long.parseLong(timestampPart);
        } catch (NumberFormatException ex) {
            throw invalidSignature("Invalid webhook signature timestamp.");
        }

        if (maxAgeSeconds > 0) {
            long age = Math.abs(Instant.now().getEpochSecond() - unixSeconds);
            if (age > maxAgeSeconds) {
                throw invalidSignature("Webhook signature timestamp is outside the allowed window.");
            }
        }

        String normalizedV1 = v1Part.toLowerCase(Locale.ROOT);
        if (normalizedV1.length() != HEX_SHA256_LENGTH || !isHex(normalizedV1)) {
            throw invalidSignature("Malformed HMAC-SHA256 signature value.");
        }

        String expectedHex = computeSignatureHex(timestampPart, rawBody);
        boolean matches = MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                normalizedV1.getBytes(StandardCharsets.UTF_8)
        );
        if (!matches) {
            throw invalidSignature("Webhook signature verification failed.");
        }

        return unixSeconds;
    }

    public String computeSignatureHex(String timestampSeconds, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALGORITHM));
            mac.update(timestampSeconds.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            byte[] digest = mac.doFinal(rawBody);
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 webhook signature", ex);
        }
    }

    private boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean valid = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!valid) {
                return false;
            }
        }
        return true;
    }

    private ApiException invalidSignature(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_WEBHOOK_SIGNATURE", message);
    }
}
