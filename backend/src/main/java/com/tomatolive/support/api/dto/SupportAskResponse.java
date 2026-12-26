package com.tomatolive.support.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.tracking.api.dto.EtaPayload;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Customer-safe response for POST /api/support/ask.
 * Authoritative metadata fields are populated directly by Java from verified backend data,
 * never parsed out of LLM prose. Internal operational diagnostics are never included.
 *
 * Field notes:
 * - {@code provider}: reports the source that actually produced the answer:
 *   "OPENAI" (external LLM validated by Java), "MOCK" (local mock provider),
 *   "FALLBACK_LOCAL" (deterministic local fallback after OpenAI error or rejected wording),
 *   or "LOCAL" (answered locally without invoking an LLM/mock provider, e.g., out-of-scope
 *   refusal, order-selection prompt, or no orders found).
 * - {@code evidence_as_of}: timestamp of the PostgreSQL REPEATABLE_READ snapshot used for
 *   order/payment/dispatch state. Redis rider location is read separately afterwards and carries
 *   its own recording timestamp internally; the two stores are not a single atomic snapshot.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SupportAskResponse(
        @JsonProperty("answer") String answer,
        @JsonProperty("order_id") UUID orderId,
        @JsonProperty("order_status") OrderStatus orderStatus,
        @JsonProperty("payment_status") PaymentStatus paymentStatus,
        @JsonProperty("dispatch_status") DispatchStatus dispatchStatus,
        @JsonProperty("eta") EtaPayload eta,
        @JsonProperty("delay") CustomerDelayView delay,
        @JsonProperty("needs_order_selection") Boolean needsOrderSelection,
        @JsonProperty("candidate_orders") List<CandidateOrderView> candidateOrders,
        @JsonProperty("grounded") boolean grounded,
        @JsonProperty("provider") String provider,
        @JsonProperty("tools_used") List<String> toolsUsed,
        @JsonProperty("evidence_as_of") Instant evidenceAsOf
) {
    public record CandidateOrderView(
            @JsonProperty("order_id") UUID orderId,
            @JsonProperty("status") OrderStatus status,
            @JsonProperty("payment_status") PaymentStatus paymentStatus,
            @JsonProperty("created_at") Instant createdAt,
            @JsonProperty("updated_at") Instant updatedAt
    ) {
    }
}
