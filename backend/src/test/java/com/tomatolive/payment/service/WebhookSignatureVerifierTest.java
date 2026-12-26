package com.tomatolive.payment.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.payment.config.PaymentWebhookProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookSignatureVerifierTest {

    private static final String TEST_SECRET = "unit-test-webhook-secret-key";

    @Test
    void verifiesValidSignatureOnExactRawBytes() {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
                new PaymentWebhookProperties(TEST_SECRET, 0, "MAJOR"));
        byte[] raw = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"x\",\"amount\": 499.00}}"
                .getBytes(StandardCharsets.UTF_8);
        String ts = "1700000000";
        String sig = verifier.computeSignatureHex(ts, raw);

        long parsedTs = verifier.verifyAndExtractTimestamp("t=" + ts + ",v1=" + sig, raw);
        assertThat(parsedTs).isEqualTo(1700000000L);
    }

    @Test
    void rejectsTamperedWhitespaceOrWrongSecret() {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
                new PaymentWebhookProperties(TEST_SECRET, 0, "MAJOR"));
        WebhookSignatureVerifier otherSecret = new WebhookSignatureVerifier(
                new PaymentWebhookProperties("different-secret", 0, "MAJOR"));

        byte[] original = "{\"id\":\"evt_1\",\"amount\":499.00}".getBytes(StandardCharsets.UTF_8);
        byte[] tampered = "{\"id\":\"evt_1\", \"amount\":499.00}".getBytes(StandardCharsets.UTF_8);
        String ts = "1700000000";
        String sig = verifier.computeSignatureHex(ts, original);

        assertThatThrownBy(() -> verifier.verifyAndExtractTimestamp("t=" + ts + ",v1=" + sig, tampered))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> otherSecret.verifyAndExtractTimestamp("t=" + ts + ",v1=" + sig, original))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void enforcesOptionalMaxAgeOnlyWhenConfigured() {
        long oldTs = Instant.now().getEpochSecond() - 600;
        byte[] raw = "{}".getBytes(StandardCharsets.UTF_8);

        WebhookSignatureVerifier strict = new WebhookSignatureVerifier(
                new PaymentWebhookProperties(TEST_SECRET, 300, "MAJOR"));
        String sig = strict.computeSignatureHex(String.valueOf(oldTs), raw);
        assertThatThrownBy(() -> strict.verifyAndExtractTimestamp("t=" + oldTs + ",v1=" + sig, raw))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        WebhookSignatureVerifier lenient = new WebhookSignatureVerifier(
                new PaymentWebhookProperties(TEST_SECRET, 0, "MAJOR"));
        assertThat(lenient.verifyAndExtractTimestamp("t=" + oldTs + ",v1=" + sig, raw)).isEqualTo(oldTs);
    }

    @Test
    void rejectsMalformedHeadersAndBlankSecret() {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
                new PaymentWebhookProperties(TEST_SECRET, 0, "MAJOR"));
        byte[] raw = "{}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> verifier.verifyAndExtractTimestamp(null, raw))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> verifier.verifyAndExtractTimestamp("t=abc,v1=123", raw))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> new WebhookSignatureVerifier(new PaymentWebhookProperties(" ", 0, "MAJOR")))
                .isInstanceOf(IllegalStateException.class);
    }
}
