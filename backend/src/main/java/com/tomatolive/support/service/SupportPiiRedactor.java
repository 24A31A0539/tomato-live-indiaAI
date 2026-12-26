package com.tomatolive.support.service;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * Redacts common customer-typed PII (emails, phone numbers, card-like digit sequences)
 * before forwarding untrusted question text to an external LLM provider.
 * Leaves UUID order references intact.
 */
@Component
public class SupportPiiRedactor {

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}"
    );

    // 13-19 digits with optional single space or hyphen separators (card-like numbers)
    private static final Pattern CARD_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9\\-])(?:\\d[ -]?){13,19}(?![A-Za-z0-9\\-])"
    );

    // Phone numbers: +country code optional, 10-15 digits with optional spaces/hyphens/parentheses.
    // Guarded with hex/hyphen lookarounds so UUID segments are never altered.
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9\\-])(?:\\+?\\d{1,3}[\\s.-]?)?(?:\\(\\d{2,4}\\)[\\s.-]?)?\\d{3,5}[\\s.-]?\\d{3,5}[\\s.-]?\\d{0,4}(?![A-Za-z0-9\\-])"
    );

    public String redact(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return rawText;
        }
        String result = EMAIL_PATTERN.matcher(rawText).replaceAll("[REDACTED_EMAIL]");
        result = CARD_PATTERN.matcher(result).replaceAll(match -> {
            String digits = match.group().replaceAll("\\D", "");
            return (digits.length() >= 13 && digits.length() <= 19) ? "[REDACTED_CARD]" : match.group();
        });
        result = PHONE_PATTERN.matcher(result).replaceAll(match -> {
            String digits = match.group().replaceAll("\\D", "");
            return (digits.length() >= 10 && digits.length() <= 15) ? "[REDACTED_PHONE]" : match.group();
        });
        return result;
    }
}
