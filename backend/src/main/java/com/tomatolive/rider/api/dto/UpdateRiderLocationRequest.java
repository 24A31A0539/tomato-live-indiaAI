package com.tomatolive.rider.api.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;

public record UpdateRiderLocationRequest(
        @NotNull(message = "lat is required")
        @DecimalMin(value = "-90.0", message = "lat must be >= -90")
        @DecimalMax(value = "90.0", message = "lat must be <= 90")
        BigDecimal lat,

        @NotNull(message = "lng is required")
        @DecimalMin(value = "-180.0", message = "lng must be >= -180")
        @DecimalMax(value = "180.0", message = "lng must be <= 180")
        BigDecimal lng,

        @JsonDeserialize(using = FlexibleInstantDeserializer.class)
        Instant timestamp
) {
    /**
     * Accepts ISO-8601 timestamps as well as numeric Unix epoch seconds or milliseconds.
     */
    public static class FlexibleInstantDeserializer extends JsonDeserializer<Instant> {
        @Override
        public Instant deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            JsonToken token = p.currentToken();
            if (token == JsonToken.VALUE_NULL) {
                return null;
            }
            if (token == JsonToken.VALUE_NUMBER_INT) {
                long value = p.getLongValue();
                // Values >= 1e12 are epoch milliseconds; smaller positive values are epoch seconds
                return value >= 1_000_000_000_000L
                        ? Instant.ofEpochMilli(value)
                        : Instant.ofEpochSecond(value);
            }
            if (token == JsonToken.VALUE_NUMBER_FLOAT) {
                BigDecimal value = p.getDecimalValue();
                long seconds = value.longValue();
                long nanos = value.subtract(BigDecimal.valueOf(seconds))
                        .movePointRight(9)
                        .longValue();
                return Instant.ofEpochSecond(seconds, nanos);
            }
            if (token == JsonToken.VALUE_STRING) {
                String text = p.getText().trim();
                if (text.isEmpty()) {
                    return null;
                }
                try {
                    return Instant.parse(text);
                } catch (DateTimeParseException ex) {
                    try {
                        long value = Long.parseLong(text);
                        return value >= 1_000_000_000_000L
                                ? Instant.ofEpochMilli(value)
                                : Instant.ofEpochSecond(value);
                    } catch (NumberFormatException ignored) {
                        return (Instant) ctxt.handleWeirdStringValue(Instant.class, text,
                                "Expected ISO-8601 timestamp or Unix epoch seconds/millis");
                    }
                }
            }
            return (Instant) ctxt.handleUnexpectedToken(Instant.class, p);
        }
    }
}
