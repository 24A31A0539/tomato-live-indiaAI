package com.tomatolive.payment.api.dto;

import com.tomatolive.order.domain.PaymentStatus;

import java.util.List;
import java.util.UUID;

public record OrderPaymentsResponse(
        UUID orderId,
        PaymentStatus paymentStatus,
        List<PaymentResponse> attempts
) {
}
