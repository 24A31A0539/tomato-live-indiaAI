package com.tomatolive.payment.api;

import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.payment.api.dto.InitiatePaymentRequest;
import com.tomatolive.payment.api.dto.OrderPaymentsResponse;
import com.tomatolive.payment.api.dto.PaymentResponse;
import com.tomatolive.payment.api.dto.WebhookResponse;
import com.tomatolive.payment.service.PaymentService;
import com.tomatolive.payment.service.PaymentTransactionalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "Payments", description = "Payment initiation, payment attempt history, and signed HMAC webhook.")
public class PaymentController {

    public static final String SIGNATURE_HEADER = "X-Signature";

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/initiate")
    @Operation(
            summary = "Create or reuse a PENDING payment attempt for the customer's order",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
    )
    public ResponseEntity<PaymentResponse> initiate(
            @AuthenticationPrincipal AuthenticatedUser customer,
            @Valid @RequestBody InitiatePaymentRequest request
    ) {
        PaymentTransactionalService.InitiateResult result =
                paymentService.initiatePayment(customer.userId(), request.orderId());
        if (result.created()) {
            return ResponseEntity.status(HttpStatus.CREATED).body(result.payment());
        }
        return ResponseEntity.ok(result.payment());
    }

    @GetMapping("/orders/{orderId}")
    @Operation(
            summary = "Get payment status and full attempt history for the customer's order",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
    )
    public ResponseEntity<OrderPaymentsResponse> getOrderPayments(
            @AuthenticationPrincipal AuthenticatedUser customer,
            @PathVariable UUID orderId
    ) {
        return ResponseEntity.ok(paymentService.getOrderPayments(customer.userId(), orderId));
    }

    @PostMapping("/webhook")
    @Operation(summary = "Receive signed payment provider webhook (X-Signature: t=<unix>,v1=<hex HMAC-SHA256>)")
    public ResponseEntity<WebhookResponse> webhook(
            @RequestHeader(value = SIGNATURE_HEADER, required = false) String signatureHeader,
            @RequestBody byte[] rawBody
    ) {
        return ResponseEntity.ok(paymentService.handleWebhook(signatureHeader, rawBody));
    }
}
