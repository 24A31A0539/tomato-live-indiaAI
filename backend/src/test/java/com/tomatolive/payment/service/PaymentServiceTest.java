package com.tomatolive.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.CustomerProfile;
import com.tomatolive.identity.domain.RestaurantProfile;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.repository.CustomerProfileRepository;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.payment.api.dto.WebhookPayload;
import com.tomatolive.payment.api.dto.WebhookResponse;
import com.tomatolive.payment.config.PaymentWebhookProperties;
import com.tomatolive.payment.domain.Payment;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import com.tomatolive.payment.domain.PaymentWebhookEvent;
import com.tomatolive.payment.domain.WebhookProcessingStatus;
import com.tomatolive.payment.repository.PaymentRepository;
import com.tomatolive.payment.repository.PaymentWebhookEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final String TEST_SECRET = "unit-test-webhook-secret-key";

    @Mock private OrderRepository orderRepository;
    @Mock private CustomerProfileRepository customerProfileRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private PaymentWebhookEventRepository webhookEventRepository;

    private WebhookSignatureVerifier verifier;
    private PaymentTransactionalService txService;
    private PaymentService paymentService;

    private UUID orderId;
    private UUID customerUserId;
    private CustomerProfile customer;
    private Order order;

    @BeforeEach
    void setUp() {
        PaymentWebhookProperties props = new PaymentWebhookProperties(TEST_SECRET, 0, "MAJOR");
        verifier = new WebhookSignatureVerifier(props);
        txService = new PaymentTransactionalService(
                orderRepository, customerProfileRepository, paymentRepository, webhookEventRepository, props
        );
        paymentService = new PaymentService(verifier, txService, new ObjectMapper());

        orderId = UUID.randomUUID();
        customerUserId = UUID.randomUUID();
        User custUser = new User("c@example.com", "hash", "Customer", null);
        ReflectionTestUtils.setField(custUser, "id", customerUserId);
        customer = new CustomerProfile(custUser);
        ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());

        User owner = new User("o@example.com", "hash", "Owner", null);
        RestaurantProfile restaurant = new RestaurantProfile(owner, "Spice", "Addr", BigDecimal.ONE, BigDecimal.ONE);
        order = new Order(customer, restaurant, "INR", new BigDecimal("499.00"),
                "Home", null, null, "k1", "0".repeat(64));
        ReflectionTestUtils.setField(order, "id", orderId);
    }

    @Test
    void succeededWebhookMarksOrderPaidWithoutChangingExternalOrderStatus() {
        byte[] raw = jsonEvent("evt_ok", "payment.succeeded", orderId, "499.00");
        String header = sign("1700000100", raw);

        when(webhookEventRepository.findByEventId("evt_ok")).thenReturn(Optional.empty());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(webhookEventRepository.findLatestProcessedTimestamp(orderId, WebhookProcessingStatus.PROCESSED))
                .thenReturn(Optional.empty());
        when(paymentRepository.findByOrderIdAndStatus(orderId, PaymentRecordStatus.PENDING))
                .thenReturn(Optional.empty());
        when(paymentRepository.findMaxAttemptNumber(orderId)).thenReturn(0);
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(webhookEventRepository.saveAndFlush(any(PaymentWebhookEvent.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        WebhookResponse res = paymentService.handleWebhook(header, raw);

        assertThat(res.paymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(res.duplicate()).isFalse();
        assertThat(res.ignored()).isFalse();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PLACED);
        assertThat(order.getDispatchStatus()).isEqualTo(DispatchStatus.IDLE);
        assertThatCode(order::ensurePaidBeforeAcceptance).doesNotThrowAnyException();
    }

    @Test
    void failedEventNeverDowngradesPaidOrder() {
        order.markPaymentPaid();
        byte[] raw = jsonEvent("evt_late_fail", "payment.failed", orderId, "499.00");
        String header = sign("1700000200", raw);

        when(webhookEventRepository.findByEventId("evt_late_fail")).thenReturn(Optional.empty());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(webhookEventRepository.saveAndFlush(any(PaymentWebhookEvent.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        WebhookResponse res = paymentService.handleWebhook(header, raw);

        assertThat(res.ignored()).isTrue();
        assertThat(res.note()).isEqualTo("ALREADY_PAID");
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    @Test
    void staleSucceededEventIsIgnoredAndDoesNotHijackNewerRetryAttempt() {
        Payment retryAttempt = new Payment(order, 2, "WEBHOOK_MOCK");
        ReflectionTestUtils.setField(retryAttempt, "id", UUID.randomUUID());
        byte[] raw = jsonEvent("evt_stale_ok", "payment.succeeded", orderId, "499.00");
        String header = sign("1700000050", raw);

        when(webhookEventRepository.findByEventId("evt_stale_ok")).thenReturn(Optional.empty());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(webhookEventRepository.findLatestProcessedTimestamp(orderId, WebhookProcessingStatus.PROCESSED))
                .thenReturn(Optional.of(1700000100L));
        when(webhookEventRepository.saveAndFlush(any(PaymentWebhookEvent.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        WebhookResponse res = paymentService.handleWebhook(header, raw);

        assertThat(res.ignored()).isTrue();
        assertThat(res.note()).isEqualTo("OUT_OF_ORDER_STALE");
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(retryAttempt.getStatus()).isEqualTo(PaymentRecordStatus.PENDING);
    }

    @Test
    void retryCreatesNewAttemptAfterFailureWithoutErasingHistory() {
        when(customerProfileRepository.findByUserId(customerUserId)).thenReturn(Optional.of(customer));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrderIdAndStatus(orderId, PaymentRecordStatus.PENDING))
                .thenReturn(Optional.empty());
        when(paymentRepository.findMaxAttemptNumber(orderId)).thenReturn(1);
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        PaymentTransactionalService.InitiateResult result =
                paymentService.initiatePayment(customerUserId, orderId);

        assertThat(result.created()).isTrue();
        assertThat(result.payment().attemptNumber()).isEqualTo(2);
        assertThat(result.payment().status()).isEqualTo(PaymentRecordStatus.PENDING);
    }

    @Test
    void amountMismatchIsRejected() {
        byte[] raw = jsonEvent("evt_bad_amt", "payment.succeeded", orderId, "1.00");
        String header = sign("1700000100", raw);

        when(webhookEventRepository.findByEventId("evt_bad_amt")).thenReturn(Optional.empty());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> paymentService.handleWebhook(header, raw))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(a.getCode()).isEqualTo("PAYMENT_AMOUNT_MISMATCH");
                });
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void minorUnitConversionHandlesPaiseAndRejectsDecimals() {
        PaymentTransactionalService minorTx = new PaymentTransactionalService(
                orderRepository, customerProfileRepository, paymentRepository, webhookEventRepository,
                new PaymentWebhookProperties(TEST_SECRET, 0, "MINOR")
        );

        assertThat(minorTx.convertToMajorUnits(new BigDecimal("49900"))).isEqualByComparingTo("499.00");
        assertThatThrownBy(() -> minorTx.convertToMajorUnits(new BigDecimal("49900.5")))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void concurrentDuplicateWebhookRecoversViaFreshRead() {
        byte[] raw = jsonEvent("evt_race", "payment.succeeded", orderId, "499.00");
        String header = sign("1700000100", raw);
        PaymentWebhookEvent stored = new PaymentWebhookEvent(
                "evt_race", "payment.succeeded", orderId, UUID.randomUUID(),
                new BigDecimal("499.00"), 1700000100L, WebhookProcessingStatus.PROCESSED, "OK",
                new String(raw, StandardCharsets.UTF_8)
        );
        order.markPaymentPaid();

        when(webhookEventRepository.findByEventId("evt_race"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(stored));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(webhookEventRepository.saveAndFlush(any(PaymentWebhookEvent.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key uq_payment_webhook_events_event_id"));

        WebhookResponse res = paymentService.handleWebhook(header, raw);
        assertThat(res.duplicate()).isTrue();
        assertThat(res.paymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    @Test
    void ensurePaidBeforeAcceptanceBlocksPendingAndFailedOrders() {
        assertThatThrownBy(order::ensurePaidBeforeAcceptance)
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException a = (ApiException) ex;
                    assertThat(a.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(a.getCode()).isEqualTo("ORDER_NOT_PAID");
                });

        order.markPaymentFailed();
        assertThatThrownBy(order::ensurePaidBeforeAcceptance)
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("ORDER_NOT_PAID"));

        order.markPaymentPaid();
        assertThatCode(order::ensurePaidBeforeAcceptance).doesNotThrowAnyException();
    }

    @Test
    void webhookForCancelledOrderIsIgnoredAndDoesNotCapturePayment() {
        order.cancel(null, com.tomatolive.identity.domain.RoleName.CUSTOMER, "cancelled", java.time.Instant.now());
        byte[] raw = jsonEvent("evt_cancelled", "payment.succeeded", orderId, "499.00");
        String header = sign("1700000100", raw);

        when(webhookEventRepository.findByEventId("evt_cancelled")).thenReturn(Optional.empty());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        WebhookResponse res = paymentService.handleWebhook(header, raw);
        assertThat(res.ignored()).isTrue();
        assertThat(res.note()).isEqualTo("ORDER_CANCELLED");
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    private byte[] jsonEvent(String id, String type, UUID orderUuid, String amount) {
        return ("{\"id\":\"" + id + "\",\"type\":\"" + type + "\",\"data\":{\"order_id\":\""
                + orderUuid + "\",\"amount\":" + amount + "}}").getBytes(StandardCharsets.UTF_8);
    }

    private String sign(String ts, byte[] raw) {
        return "t=" + ts + ",v1=" + verifier.computeSignatureHex(ts, raw);
    }
}
