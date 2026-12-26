package com.tomatolive.support.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Customer request payload for POST /api/support/ask.
 * Customer identity is ALWAYS derived from the Bearer JWT, never from this payload.
 */
public record SupportAskRequest(
        @NotBlank(message = "Question is required.")
        @Size(max = 500, message = "Question must not exceed 500 characters.")
        @JsonProperty("question")
        String question,

        @JsonProperty("order_id")
        UUID orderId
) {
}
