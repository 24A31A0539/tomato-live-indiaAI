package com.tomatolive.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.payment.api.dto.OrderPaymentsResponse;
import com.tomatolive.payment.api.dto.WebhookPayload;
import com.tomatolive.payment.api.dto.WebhookResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

/**
 * Orchestrates payment operations without holding an open DB transaction across HMAC checks
 * or concurrent webhook duplicate recovery.
 */
@Service
public class PaymentService {

    private final WebhookSignatureVerifier signatureVerifier;
    private final PaymentTransactionalService txService;
    private final ObjectMapper objectMapper;

    public PaymentService(
            WebhookSignatureVerifier signatureVerifier,
            PaymentTransactionalService txService,
            ObjectMapper objectMapper
    ) {
        this.signatureVerifier = signatureVerifier;
        this.txService = txService;
        this.objectMapper = objectMapper;
    }

    public PaymentTransactionalService.InitiateResult initiatePayment(UUID userId, UUID orderId) {
        try {
            return txService.initiatePayment(userId, orderId);
        } catch (DataIntegrityViolationException ex) {
            if (containsConstraint(ex, "uq_payments_one_pending_per_order")) {
                // Concurrent initiate race: reuse the winning PENDING attempt cleanly
                return txService.initiatePayment(userId, orderId);
            }
            throw ex;
        }
    }

    public OrderPaymentsResponse getOrderPayments(UUID userId, UUID orderId) {
        return txService.getOrderPayments(userId, orderId);
    }

    public WebhookResponse handleWebhook(String signatureHeader, byte[] rawBody) {
        long signatureTimestamp = signatureVerifier.verifyAndExtractTimestamp(signatureHeader, rawBody);

        String rawJson = new String(rawBody, StandardCharsets.UTF_8);
        WebhookPayload payload = parsePayload(rawBody);

        if (payload.id() == null || payload.id().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD", "Webhook id is required.");
        }
        if (payload.type() == null || payload.type().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD", "Webhook type is required.");
        }

        String eventId = payload.id().trim();
        Optional<WebhookResponse> duplicate = txService.findDuplicateResponse(eventId);
        if (duplicate.isPresent()) {
            return duplicate.get();
        }

        try {
            return txService.processWebhook(payload, signatureTimestamp, rawJson);
        } catch (DataIntegrityViolationException ex) {
            if (containsConstraint(ex, "uq_payment_webhook_events_event_id")) {
                return txService.findDuplicateResponse(eventId).orElseThrow(() -> ex);
            }
            throw ex;
        }
    }

    private WebhookPayload parsePayload(byte[] rawBody) {
        try {
            return objectMapper.readValue(rawBody, WebhookPayload.class);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                    "Webhook body could not be parsed as valid JSON.");
        }
    }

    private boolean containsConstraint(DataIntegrityViolationException ex, String constraintName) {
        Throwable cause = ex.getMostSpecificCause();
        return cause != null && cause.getMessage() != null && cause.getMessage().contains(constraintName);
    }
}
