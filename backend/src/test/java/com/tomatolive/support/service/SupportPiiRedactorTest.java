package com.tomatolive.support.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SupportPiiRedactorTest {

    private final SupportPiiRedactor redactor = new SupportPiiRedactor();

    @Test
    void redactsEmailPhoneAndCardWhilePreservingUuidOrderId() {
        String orderId = "2c8b6f7a-9b14-4d8d-8e62-1f0a5c9e1234";
        String input = "Order " + orderId + " contact me at user.name+1@example.com or +91 98765 43210 card 4111-1111-1111-1234";

        String out = redactor.redact(input);
        assertThat(out).contains(orderId);
        assertThat(out).contains("[REDACTED_EMAIL]");
        assertThat(out).contains("[REDACTED_PHONE]");
        assertThat(out).contains("[REDACTED_CARD]");
        assertThat(out)
                .doesNotContain("user.name+1@example.com")
                .doesNotContain("98765 43210")
                .doesNotContain("4111-1111-1111-1234");
    }
}
