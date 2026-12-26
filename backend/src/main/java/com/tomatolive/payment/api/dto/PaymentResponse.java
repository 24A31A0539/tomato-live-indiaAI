package com.tomatolive.payment.api.dto;

import com.tomatolive.payment.domain.Payment;
import com.tomatolive.payment.domain.PaymentRecordStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentResponse(
        UUID paymentId,
        UUID orderId,
        int attemptNumber,
        BigDecimal amount,
        String currency,
        PaymentRecordStatus status,
        String provider,
        String providerReference,
        Instant paidAt,
        Instant failedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static PaymentResponse from(Payment p) {
        return new PaymentResponse(
                p.getId(),
                p.getOrder().getId(),
                p.getAttemptNumber(),
                p.getAmount(),
                p.getCurrency(),
                p.getStatus(),
                p.getProvider(),
                p.getProviderReference(),
                p.getPaidAt(),
                p.getFailedAt(),
                p.getCreatedAt(),
                p.getUpdatedAt()
        );
    }
}
