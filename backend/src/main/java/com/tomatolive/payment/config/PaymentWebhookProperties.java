package com.tomatolive.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.payment.webhook")
public record PaymentWebhookProperties(
        String secret,
        long maxAgeSeconds,
        String amountUnit
) {
    public enum AmountUnit {
        MAJOR,
        MINOR
    }

    public AmountUnit resolvedAmountUnit() {
        if (amountUnit == null || amountUnit.isBlank()) {
            return AmountUnit.MAJOR;
        }
        String normalized = amountUnit.trim().toUpperCase();
        return switch (normalized) {
            case "MAJOR" -> AmountUnit.MAJOR;
            case "MINOR" -> AmountUnit.MINOR;
            default -> throw new IllegalStateException(
                    "Invalid PAYMENT_WEBHOOK_AMOUNT_UNIT '" + amountUnit + "'. Expected MAJOR or MINOR.");
        };
    }
}
