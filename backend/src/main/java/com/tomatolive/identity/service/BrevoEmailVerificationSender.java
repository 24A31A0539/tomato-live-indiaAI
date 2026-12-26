package com.tomatolive.identity.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.identity.config.EmailProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sends 6-digit verification OTP emails through Brevo's transactional REST API (/v3/smtp/email).
 * Never logs API keys, plaintext OTPs, recipient addresses, or raw error response bodies.
 */
public class BrevoEmailVerificationSender implements EmailVerificationSender {

    private static final Logger log = LoggerFactory.getLogger(BrevoEmailVerificationSender.class);
    private static final String EMAIL_SUBJECT = "Verify your Tomato Live account";

    private final EmailProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public BrevoEmailVerificationSender(
            EmailProperties properties,
            ObjectMapper objectMapper,
            HttpClient httpClient
    ) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public void sendVerificationEmail(
            UUID userId,
            String recipientEmail,
            String recipientName,
            String otp,
            Instant expiresAt
    ) {
        String correlationId = UUID.randomUUID().toString();
        EmailProperties.BrevoProperties cfg = properties.resolvedBrevo();
        long ttlMinutes = Math.max(1L, properties.resolvedOtpTtlSeconds() / 60L);

        String safeName = escapeHtml(recipientName);
        String safeOtp = escapeHtml(otp);
        String spacedOtp = formatSpacedOtp(safeOtp);
        String html = buildHtmlEmail(safeName, safeOtp, spacedOtp, ttlMinutes);

        String text = "Hi " + recipientName + ",\n\n"
                + "Welcome to Tomato Live! Use the verification code below to confirm your email address:\n\n"
                + "Your verification code: " + otp + "\n\n"
                + "This code expires in " + ttlMinutes + " minutes and can only be used once.\n\n"
                + "If you did not request registration on Tomato Live, you can safely ignore this email.\n\n"
                + "— The Tomato Live Team";

        Map<String, Object> body = Map.of(
                "sender", Map.of(
                        "name", cfg.resolvedSenderName(),
                        "email", cfg.senderEmail().trim()
                ),
                "to", List.of(Map.of(
                        "email", recipientEmail,
                        "name", recipientName
                )),
                "subject", EMAIL_SUBJECT,
                "htmlContent", html,
                "textContent", text
        );

        final String json;
        try {
            json = objectMapper.writeValueAsString(body);
        } catch (IOException ex) {
            log.error("event=VERIFICATION_OTP_EMAIL_FAILED correlation_id={} user_id={} error_category=SERIALIZATION_ERROR",
                    correlationId, userId);
            return;
        }

        URI endpoint = URI.create(cfg.resolvedBaseUrl() + "/v3/smtp/email");
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .header("api-key", cfg.apiKey().trim())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("X-Correlation-ID", correlationId)
                .timeout(Duration.ofMillis(cfg.resolvedReadTimeoutMs()))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                String messageId = extractMessageId(response.body());
                log.info("event=VERIFICATION_OTP_EMAIL_ACCEPTED correlation_id={} user_id={} http_status={} provider_message_id={}",
                        correlationId, userId, status, messageId);
            } else {
                log.error("event=VERIFICATION_OTP_EMAIL_FAILED correlation_id={} user_id={} http_status={} error_category={}",
                        correlationId, userId, status, classifyHttpError(status));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("event=VERIFICATION_OTP_EMAIL_FAILED correlation_id={} user_id={} error_category=INTERRUPTED",
                    correlationId, userId);
        } catch (HttpTimeoutException ex) {
            log.error("event=VERIFICATION_OTP_EMAIL_FAILED correlation_id={} user_id={} error_category=TIMEOUT",
                    correlationId, userId);
        } catch (IOException ex) {
            log.error("event=VERIFICATION_OTP_EMAIL_FAILED correlation_id={} user_id={} error_category=NETWORK_IO_ERROR",
                    correlationId, userId);
        }
    }

    private String extractMessageId(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return "none";
        }
        try {
            JsonNode node = objectMapper.readTree(responseBody);
            String msgId = node.path("messageId").asText("");
            if (msgId.isBlank()) {
                return "none";
            }
            return msgId.replaceAll("[^A-Za-z0-9._:@-]", "");
        } catch (IOException ex) {
            return "unparsed";
        }
    }

    private static String classifyHttpError(int status) {
        if (status == 401 || status == 403) return "PROVIDER_AUTH_REJECTED";
        if (status == 429) return "PROVIDER_RATE_LIMITED";
        if (status >= 400 && status < 500) return "PROVIDER_CLIENT_ERROR";
        if (status >= 500) return "PROVIDER_SERVER_ERROR";
        return "PROVIDER_UNEXPECTED_STATUS";
    }

    private static String formatSpacedOtp(String otp) {
        if (otp == null || otp.length() != 6) {
            return otp == null ? "" : otp;
        }
        return otp.substring(0, 3) + " " + otp.substring(3, 6);
    }

    private static String buildHtmlEmail(String safeName, String safeOtp, String spacedOtp, long ttlMinutes) {
        return """
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>Verify your Tomato Live account</title>
                </head>
                <body style="margin:0;padding:0;background-color:#fcfaf7;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#221c19;">
                  <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="background-color:#fcfaf7;padding:32px 16px;">
                    <tr>
                      <td align="center">
                        <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="max-width:560px;background-color:#ffffff;border-radius:20px;border:1px solid #ece3d8;overflow:hidden;">
                          <tr>
                            <td style="background-color:#e54325;padding:24px 32px;">
                              <span style="font-size:22px;font-weight:800;letter-spacing:-0.02em;color:#ffffff;">Tomato<span style="color:#ffd8cc;">.</span>live</span>
                              <div style="font-size:11px;font-weight:600;letter-spacing:0.14em;text-transform:uppercase;color:#ffe6df;margin-top:4px;">Fresh &bull; Local</div>
                            </td>
                          </tr>
                          <tr>
                            <td style="padding:32px;">
                              <h1 style="margin:0 0 12px;font-size:24px;line-height:1.25;font-weight:800;color:#161210;">Verify your Tomato Live account</h1>
                              <p style="margin:0 0 16px;font-size:15px;line-height:1.6;color:#4c423c;">Hi {{NAME}},</p>
                              <p style="margin:0 0 24px;font-size:15px;line-height:1.6;color:#4c423c;">Enter the 6-digit verification code below on the Tomato Live verification screen to activate your account.</p>
                              <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="margin:0 0 24px;">
                                <tr>
                                  <td align="center" style="background-color:#fff5f2;border:1px solid #ffd8cc;border-radius:16px;padding:22px 16px;">
                                    <div style="font-size:11px;font-weight:700;letter-spacing:0.14em;text-transform:uppercase;color:#c93318;margin-bottom:8px;">Verification Code</div>
                                    <div aria-label="{{OTP}}" style="font-family:'SFMono-Regular',Consolas,'Liberation Mono',Menlo,monospace;font-size:34px;line-height:1.1;font-weight:800;letter-spacing:0.24em;color:#161210;">{{SPACED_OTP}}</div>
                                  </td>
                                </tr>
                              </table>
                              <p style="margin:0 0 16px;font-size:13px;line-height:1.6;color:#766a62;"><strong>Expires in {{TTL}} minutes.</strong> For your security, do not share this code with anyone. It can only be used once.</p>
                              <p style="margin:0;padding:14px 16px;background-color:#fff9ed;border:1px solid #fef0d1;border-radius:12px;font-size:13px;line-height:1.5;color:#78350f;">
                                Didn&rsquo;t request registration on Tomato Live? You can safely ignore this email.
                              </p>
                            </td>
                          </tr>
                          <tr>
                            <td style="padding:18px 32px;background-color:#f6f1ea;border-top:1px solid #ece3d8;font-size:12px;line-height:1.5;color:#766a62;">
                              &copy; Tomato Live
                            </td>
                          </tr>
                        </table>
                      </td>
                    </tr>
                  </table>
                </body>
                </html>
                """
                .replace("{{NAME}}", safeName)
                .replace("{{OTP}}", safeOtp)
                .replace("{{SPACED_OTP}}", spacedOtp)
                .replace("{{TTL}}", String.valueOf(ttlMinutes));
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
