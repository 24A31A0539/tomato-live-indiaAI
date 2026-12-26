package com.tomatolive.rider.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

/**
 * Exact official India AI Open response contract for GET /api/riders/{id}/offers:
 *   {"offers":[{"offer_id":"...","order_id":"..."}]}
 */
public record RiderOffersResponse(List<OfferEntry> offers) {

    public record OfferEntry(
            @JsonProperty("offer_id") UUID offerId,
            @JsonProperty("order_id") UUID orderId
    ) {
    }
}
