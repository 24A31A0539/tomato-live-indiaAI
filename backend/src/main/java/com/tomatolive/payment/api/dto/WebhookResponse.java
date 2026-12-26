package com.tomatolive.payment.api.dto;

import com.tomatolive.order.domain.PaymentStatus;

import java.util.UUID;

public record WebhookResponse(
        String eventId,
        String type,
        UUID orderId,
        PaymentStatus paymentStatus,
        boolean duplicate,
        boolean ignored,
        String note
) {
}
