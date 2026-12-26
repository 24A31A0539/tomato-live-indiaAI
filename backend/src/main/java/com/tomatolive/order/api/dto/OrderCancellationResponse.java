package com.tomatolive.order.api.dto;

import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Response returned by POST /api/orders/{id}/cancel.
 * Clearly distinguishes NOT_REQUIRED vs MANUAL_REVIEW_REQUIRED without claiming an unimplemented refund.
 */
public record OrderCancellationResponse(
        UUID id,
        OrderStatus status,
        PaymentStatus paymentStatus,
        DispatchStatus dispatchStatus,
        BigDecimal total,
        BigDecimal totalAmount,
        String currency,
        Instant cancelledAt,
        RoleName cancelledByRole,
        String cancellationReason,
        String refundStatus,
        String refundNote,
        int releasedPendingOffers,
        boolean releasedAssignedRider
) {
    public static final String REFUND_NOT_REQUIRED = "NOT_REQUIRED";
    public static final String REFUND_MANUAL_REVIEW = "MANUAL_REVIEW_REQUIRED";
}
