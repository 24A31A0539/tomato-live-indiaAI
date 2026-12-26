package com.tomatolive.identity.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.tomatolive.identity.config.EmailConfig;
import com.tomatolive.identity.config.EmailProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class BrevoEmailVerificationSenderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void sendsExpectedOtpPayloadAndApiKeyHeaderWithoutLoggingSecretsOrOtp(CapturedOutput output) throws IOException {
        AtomicReference<String> receivedPath = new AtomicReference<>();
        AtomicReference<String> receivedApiKey = new AtomicReference<>();
        AtomicReference<String> receivedCorrelationId = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v3/smtp/email", exchange -> {
            receivedPath.set(exchange.getRequestURI().getPath());
            receivedApiKey.set(exchange.getRequestHeaders().getFirst("api-key"));
            receivedCorrelationId.set(exchange.getRequestHeaders().getFirst("X-Correlation-ID"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = "{\"messageId\":\"<msg-123@brevo.com>\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            String fakeKey = "xkeysib-super-secret-test-key";
            String otp = "482916";
            EmailProperties props = new EmailProperties(
                    "BREVO",
                    1800L,
                    300L,
                    5,
                    "https://tomato.example.com",
                    new EmailProperties.BrevoProperties(
                            "http://127.0.0.1:" + port,
                            fakeKey,
                            "noreply@tomato.example.com",
                            "Tomato Live",
                            2000,
                            3000
                    ),
                    new EmailProperties.ResendRateLimitProperties(10, 3, 900)
            );

            BrevoEmailVerificationSender sender = new BrevoEmailVerificationSender(
                    props, objectMapper, HttpClient.newHttpClient()
            );
            sender.sendVerificationEmail(
                    UUID.randomUUID(),
                    "user@example.com",
                    "Alice <Admin>",
                    otp,
                    Instant.now().plusSeconds(300)
            );

            assertThat(receivedPath.get()).isEqualTo("/v3/smtp/email");
            assertThat(receivedApiKey.get()).isEqualTo(fakeKey);
            assertThat(receivedCorrelationId.get()).isNotBlank();

            JsonNode payload = objectMapper.readTree(receivedBody.get());
            assertThat(payload.path("subject").asText()).isEqualTo("Verify your Tomato Live account");
            assertThat(payload.path("sender").path("email").asText()).isEqualTo("noreply@tomato.example.com");
            assertThat(payload.path("sender").path("name").asText()).isEqualTo("Tomato Live");
            assertThat(payload.path("to").get(0).path("email").asText()).isEqualTo("user@example.com");
            assertThat(payload.path("htmlContent").asText())
                    .contains("482 916")
                    .contains("Alice &lt;Admin&gt;")
                    .contains("Expires in 5 minutes")
                    .contains("safely ignore this email")
                    .contains("Tomato");
            assertThat(payload.path("textContent").asText())
                    .contains("482916")
                    .contains("5 minutes")
                    .contains("safely ignore this email");

            assertThat(output.getAll())
                    .contains("VERIFICATION_OTP_EMAIL_ACCEPTED")
                    .contains("http_status=201")
                    .contains("correlation_id=")
                    .doesNotContain(fakeKey)
                    .doesNotContain(otp)
                    .doesNotContain("482 916")
                    .doesNotContain("user@example.com");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void non2xxResponseLogsSanitizedCategoryWithoutLeakingUpstreamBodyOrSecrets(CapturedOutput output) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v3/smtp/email", exchange -> {
            byte[] resp = "{\"message\":\"bad upstream key leak\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            String fakeKey = "xkeysib-never-log-me";
            String otp = "917304";
            EmailProperties props = new EmailProperties(
                    "BREVO",
                    1800L,
                    300L,
                    5,
                    "https://tomato.example.com",
                    new EmailProperties.BrevoProperties(
                            "http://127.0.0.1:" + port, fakeKey, "noreply@tomato.example.com", "Tomato Live", 2000, 3000
                    ),
                    new EmailProperties.ResendRateLimitProperties(10, 3, 900)
            );

            BrevoEmailVerificationSender sender = new BrevoEmailVerificationSender(
                    props, objectMapper, HttpClient.newHttpClient()
            );
            sender.sendVerificationEmail(UUID.randomUUID(), "u@example.com", "User", otp, Instant.now());

            assertThat(output.getAll())
                    .contains("VERIFICATION_OTP_EMAIL_FAILED")
                    .contains("http_status=401")
                    .contains("error_category=PROVIDER_AUTH_REJECTED")
                    .contains("correlation_id=")
                    .doesNotContain(fakeKey)
                    .doesNotContain(otp)
                    .doesNotContain("bad upstream key leak");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void emailConfigFailsFastWhenBrevoCredentialsMissing() {
        EmailConfig config = new EmailConfig();

        EmailProperties missingKey = new EmailProperties(
                "BREVO", 1800L, "http://localhost:8081",
                new EmailProperties.BrevoProperties("https://api.brevo.com", "", "noreply@example.com", "Tomato", 3000, 8000),
                new EmailProperties.ResendRateLimitProperties(10, 3, 900)
        );
        assertThatThrownBy(() -> config.emailVerificationSender(missingKey, objectMapper))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BREVO_API_KEY");

        EmailProperties missingSender = new EmailProperties(
                "BREVO", 1800L, "http://localhost:8081",
                new EmailProperties.BrevoProperties("https://api.brevo.com", "key", "", "Tomato", 3000, 8000),
                new EmailProperties.ResendRateLimitProperties(10, 3, 900)
        );
        assertThatThrownBy(() -> config.emailVerificationSender(missingSender, objectMapper))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BREVO_SENDER_EMAIL");

        EmailProperties disabled = new EmailProperties(
                "DISABLED", 1800L, "http://localhost:8081", null, null
        );
        assertThat(config.emailVerificationSender(disabled, objectMapper))
                .isInstanceOf(NoOpEmailVerificationSender.class);
    }
}
