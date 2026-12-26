package com.tomatolive.payment.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.payment.api.dto.OrderPaymentsResponse;
import com.tomatolive.payment.api.dto.PaymentResponse;
import com.tomatolive.payment.api.dto.WebhookPayload;
import com.tomatolive.payment.api.dto.WebhookResponse;
import com.tomatolive.payment.config.PaymentWebhookProperties;
import com.tomatolive.payment.domain.Payment;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import com.tomatolive.payment.domain.PaymentWebhookEvent;
import com.tomatolive.payment.domain.WebhookProcessingStatus;
import com.tomatolive.payment.repository.PaymentRepository;
import com.tomatolive.payment.repository.PaymentWebhookEventRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class PaymentTransactionalService {

    private static final String EVENT_SUCCEEDED = "payment.succeeded";
    private static final String EVENT_FAILED = "payment.failed";
    private static final String DEFAULT_PROVIDER = "WEBHOOK_MOCK";

    private final OrderRepository orderRepository;
    private final CustomerProfileRepository customerProfileRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final PaymentWebhookProperties webhookProperties;

    public PaymentTransactionalService(
            OrderRepository orderRepository,
            CustomerProfileRepository customerProfileRepository,
            PaymentRepository paymentRepository,
            PaymentWebhookEventRepository webhookEventRepository,
            PaymentWebhookProperties webhookProperties
    ) {
        this.orderRepository = orderRepository;
        this.customerProfileRepository = customerProfileRepository;
        this.paymentRepository = paymentRepository;
        this.webhookEventRepository = webhookEventRepository;
        this.webhookProperties = webhookProperties;
    }

    public record InitiateResult(PaymentResponse payment, boolean created) {
    }

    @Transactional
    public InitiateResult initiatePayment(UUID userId, UUID orderId) {
        CustomerProfile customer = customerProfileRepository.findByUserId(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_PROFILE_NOT_FOUND",
                        "No customer profile is linked to this account."));

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND",
                        "Order not found."));

        if (!order.getCustomer().getId().equals(customer.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to pay for this order.");
        }

        if (order.getStatus() == OrderStatus.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_CANCELLED",
                    "Cannot initiate payment for a cancelled order.");
        }

        if (order.getPaymentStatus() == PaymentStatus.PAID) {
            throw new ApiException(HttpStatus.CONFLICT, "PAYMENT_ALREADY_COMPLETED",
                    "This order has already been paid.");
        }

        Optional<Payment> existingPending =
                paymentRepository.findByOrderIdAndStatus(order.getId(), PaymentRecordStatus.PENDING);
        if (existingPending.isPresent()) {
            return new InitiateResult(PaymentResponse.from(existingPending.get()), false);
        }

        // Preserve all prior FAILED attempts and create a new monotonic attempt row
        int nextAttempt = paymentRepository.findMaxAttemptNumber(order.getId()) + 1;
        Payment payment = new Payment(order, nextAttempt, DEFAULT_PROVIDER);
        payment = paymentRepository.saveAndFlush(payment);
        return new InitiateResult(PaymentResponse.from(payment), true);
    }

    @Transactional(readOnly = true)
    public OrderPaymentsResponse getOrderPayments(UUID userId, UUID orderId) {
        CustomerProfile customer = customerProfileRepository.findByUserId(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_PROFILE_NOT_FOUND",
                        "No customer profile is linked to this account."));

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND",
                        "Order not found."));

        if (!order.getCustomer().getId().equals(customer.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You do not have permission to view payments for this order.");
        }

        List<PaymentResponse> attempts = paymentRepository.findByOrderIdOrderByAttemptNumberDesc(orderId).stream()
                .map(PaymentResponse::from)
                .toList();
        return new OrderPaymentsResponse(order.getId(), order.getPaymentStatus(), attempts);
    }

    @Transactional(readOnly = true)
    public Optional<WebhookResponse> findDuplicateResponse(String eventId) {
        return webhookEventRepository.findByEventId(eventId)
                .map(existing -> {
                    PaymentStatus status = existing.getOrderId() != null
                            ? orderRepository.findById(existing.getOrderId()).map(Order::getPaymentStatus).orElse(null)
                            : null;
                    return new WebhookResponse(
                            existing.getEventId(),
                            existing.getEventType(),
                            existing.getOrderId(),
                            status,
                            true,
                            existing.getProcessingStatus() == WebhookProcessingStatus.IGNORED,
                            "DUPLICATE_EVENT"
                    );
                });
    }

    @Transactional
    public WebhookResponse processWebhook(WebhookPayload payload, long signatureTimestamp, String rawJson) {
        String eventId = payload.id().trim();
        String eventType = payload.type().trim();

        if (!EVENT_SUCCEEDED.equals(eventType) && !EVENT_FAILED.equals(eventType)) {
            webhookEventRepository.saveAndFlush(new PaymentWebhookEvent(
                    eventId, eventType, null, null, null, signatureTimestamp,
                    WebhookProcessingStatus.IGNORED, "UNSUPPORTED_EVENT_TYPE", rawJson
            ));
            return new WebhookResponse(eventId, eventType, null, null, false, true, "UNSUPPORTED_EVENT_TYPE");
        }

        if (payload.data() == null || payload.data().orderId() == null || payload.data().orderId().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                    "Webhook data.order_id is required.");
        }
        if (payload.data().amount() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                    "Webhook data.amount is required.");
        }

        final UUID orderId;
        try {
            orderId = UUID.fromString(payload.data().orderId().trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                    "Webhook data.order_id must be a valid UUID.");
        }

        BigDecimal normalizedAmount = convertToMajorUnits(payload.data().amount());

        // Lock order row to serialize concurrent webhooks and payment retries for the same order
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND",
                        "Order referenced by webhook was not found."));

        if (normalizedAmount.compareTo(order.getTotalAmount()) != 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PAYMENT_AMOUNT_MISMATCH",
                    "Webhook amount does not match the order total.");
        }

        // Never mutate or capture payment state for a cancelled order
        if (order.getStatus() == OrderStatus.CANCELLED) {
            webhookEventRepository.saveAndFlush(new PaymentWebhookEvent(
                    eventId, eventType, order.getId(), null, normalizedAmount, signatureTimestamp,
                    WebhookProcessingStatus.IGNORED, "ORDER_CANCELLED", rawJson
            ));
            return new WebhookResponse(
                    eventId, eventType, order.getId(), order.getPaymentStatus(), false, true, "ORDER_CANCELLED");
        }

        // Rule A/B: Never downgrade or mutate an already PAID order
        if (order.getStatus() == OrderStatus.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_CANCELLED",
                    "Cannot initiate payment for a cancelled order.");
        }

        if (order.getPaymentStatus() == PaymentStatus.PAID) {
            webhookEventRepository.saveAndFlush(new PaymentWebhookEvent(
                    eventId, eventType, order.getId(), null, normalizedAmount, signatureTimestamp,
                    WebhookProcessingStatus.IGNORED, "ALREADY_PAID", rawJson
            ));
            return new WebhookResponse(
                    eventId, eventType, order.getId(), PaymentStatus.PAID, false, true, "ALREADY_PAID");
        }

        // Rule C: Out-of-order protection — ignore events strictly older than latest processed event
        Optional<Long> latestProcessedTs = webhookEventRepository
                .findLatestProcessedTimestamp(order.getId(), WebhookProcessingStatus.PROCESSED);
        if (latestProcessedTs.isPresent() && signatureTimestamp < latestProcessedTs.get()) {
            webhookEventRepository.saveAndFlush(new PaymentWebhookEvent(
                    eventId, eventType, order.getId(), null, normalizedAmount, signatureTimestamp,
                    WebhookProcessingStatus.IGNORED, "OUT_OF_ORDER_STALE", rawJson
            ));
            return new WebhookResponse(
                    eventId, eventType, order.getId(), order.getPaymentStatus(), false, true, "OUT_OF_ORDER_STALE");
        }

        Instant now = Instant.now();
        Payment payment = paymentRepository.findByOrderIdAndStatus(order.getId(), PaymentRecordStatus.PENDING)
                .orElseGet(() -> new Payment(
                        order,
                        paymentRepository.findMaxAttemptNumber(order.getId()) + 1,
                        DEFAULT_PROVIDER
                ));

        if (EVENT_SUCCEEDED.equals(eventType)) {
            payment.markSucceeded(eventId, signatureTimestamp, now);
            order.markPaymentPaid();
        } else {
            payment.markFailed(eventId, signatureTimestamp, now);
            order.markPaymentFailed();
        }

        payment = paymentRepository.saveAndFlush(payment);
        orderRepository.saveAndFlush(order);

        webhookEventRepository.saveAndFlush(new PaymentWebhookEvent(
                eventId, eventType, order.getId(), payment.getId(), normalizedAmount, signatureTimestamp,
                WebhookProcessingStatus.PROCESSED, "OK", rawJson
        ));

        return new WebhookResponse(
                eventId, eventType, order.getId(), order.getPaymentStatus(), false, false, "OK");
    }

    BigDecimal convertToMajorUnits(BigDecimal rawAmount) {
        if (rawAmount.compareTo(BigDecimal.ZERO) < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                    "Webhook data.amount must be >= 0.");
        }
        PaymentWebhookProperties.AmountUnit unit = webhookProperties.resolvedAmountUnit();
        if (unit == PaymentWebhookProperties.AmountUnit.MINOR) {
            if (rawAmount.stripTrailingZeros().scale() > 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                        "Webhook MINOR amount must be a whole integer.");
            }
            return rawAmount.movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY);
        }
        BigDecimal rounded = rawAmount.setScale(2, RoundingMode.HALF_UP);
        if (rawAmount.compareTo(rounded) != 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_PAYLOAD",
                    "Webhook MAJOR amount must have at most 2 decimal places.");
        }
        return rounded;
    }
}
