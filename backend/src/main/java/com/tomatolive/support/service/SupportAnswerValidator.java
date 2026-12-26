package com.tomatolive.support.service;

import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import com.tomatolive.tracking.api.dto.EtaPayload;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates LLM-generated answer text against verified backend evidence so contradictory,
 * unsupported, or internal diagnostic wording never reaches the customer.
 *
 * When validation fails, SupportChatService replaces the LLM text with the deterministic
 * SupportAnswerFormatter output and sets provider=FALLBACK_LOCAL.
 */
@Component
public class SupportAnswerValidator {

    private static final long ETA_TOLERANCE_MINUTES = 2L;

    private static final List<String> FORBIDDEN_UNSUPPORTED_CLAIMS = List.of(
            "traffic jam", "heavy traffic", "traffic congestion", "road accident",
            "weather delay", "heavy rain", "kitchen broke", "stove broke",
            "refund processed", "refund has been issued"
    );

    private static final List<String> CANCELLED_CLAIMS = List.of(
            "order has been cancelled", "order is cancelled", "order canceled"
    );

    private static final List<String> FORBIDDEN_INTERNAL_LEAKS = List.of(
            "retry_count", "offer_round", "needs_attention", "last_error",
            "recommended_action_ops", "dispatch_jobs", "delivery_offers",
            "payment_webhook_events", "openai_api_key", "system prompt"
    );

    private static final String CURRENT_VERB_PREFIX =
            "\\b(?:is|was|are|already|currently|still|just|now|been|has\\s+been|have\\s+been)\\s+(?:(?:just|already|currently|still|now)\\s+)?";

    private static final Pattern DELIVERED_CLAIM = Pattern.compile(
            CURRENT_VERB_PREFIX + "(?:delivered|completed|dropped\\s+off|at\\s+your\\s+door)\\b|\\b(?:has|have)\\s+(?:just\\s+)?arrived\\b"
    );
    private static final Pattern ARRIVED_CLAIM = Pattern.compile(
            CURRENT_VERB_PREFIX + "arrived\\b"
    );
    private static final Pattern ON_THE_WAY_CLAIM = Pattern.compile(
            CURRENT_VERB_PREFIX + "(?:on\\s+(?:the|its)\\s+way|out\\s+for\\s+delivery|in\\s+transit)\\b"
    );
    private static final Pattern PICKED_UP_CURRENT_CLAIM = Pattern.compile(
            "\\b(?:is|are|currently|still|now)\\s+(?:(?:just|already|currently|still|now)\\s+)?picked\\s*up\\b"
    );
    private static final Pattern PREPARING_CLAIM = Pattern.compile(
            CURRENT_VERB_PREFIX + "(?:preparing|being\\s+prepared|cooking|in\\s+the\\s+kitchen)\\b|\\bstill\\s+preparing\\b"
    );
    private static final Pattern WAITING_ACCEPT_CLAIM = Pattern.compile(
            "\\bwaiting\\s+for\\s+the\\s+restaurant\\s+to\\s+(?:accept|confirm)\\b"
    );
    private static final Pattern ETA_MINUTES_PATTERN = Pattern.compile(
            "\\b(\\d{1,3})\\s*(?:min|mins|minute|minutes)\\b"
    );
    private static final Pattern ETA_CONTEXT_PATTERN = Pattern.compile(
            "\\b(?:eta|arriv|deliver|away|about|around|approximately|in\\s+\\d{1,3}\\s*(?:min|mins|minute|minutes))\\b"
    );

    public ValidationResult validate(String candidateAnswer, SupportOrderSnapshot snapshot) {
        if (candidateAnswer == null || candidateAnswer.isBlank()) {
            return ValidationResult.reject("BLANK_ANSWER");
        }
        if (candidateAnswer.length() > 1200) {
            return ValidationResult.reject("ANSWER_TOO_LONG");
        }

        String lower = candidateAnswer.toLowerCase(Locale.ROOT);

        for (String leak : FORBIDDEN_INTERNAL_LEAKS) {
            if (lower.contains(leak)) {
                return ValidationResult.reject("INTERNAL_DETAIL_LEAK");
            }
        }
        for (String unsupported : FORBIDDEN_UNSUPPORTED_CLAIMS) {
            if (lower.contains(unsupported)) {
                return ValidationResult.reject("UNSUPPORTED_CAUSE_CLAIM");
            }
        }

        OrderStatus actual = snapshot.status();

        if (actual != OrderStatus.CANCELLED) {
            for (String claim : CANCELLED_CLAIMS) {
                if (lower.contains(claim)) {
                    return ValidationResult.reject("CONTRADICTORY_STATUS_CANCELLED");
                }
            }
        }

        // 1. Bidirectional explicit enum status checks (reject both earlier AND later contradictory statuses)
        for (OrderStatus status : OrderStatus.values()) {
            if (status == actual) {
                continue;
            }
            if (mentionsExplicitStatusAsCurrent(lower, status)) {
                return ValidationResult.reject("CONTRADICTORY_STATUS_" + status.name());
            }
        }

        // 2. Natural-language lifecycle claims
        if (actual != OrderStatus.DELIVERED && (DELIVERED_CLAIM.matcher(lower).find() || ARRIVED_CLAIM.matcher(lower).find())) {
            return ValidationResult.reject("CONTRADICTORY_NL_DELIVERED");
        }
        if (actual != OrderStatus.PICKED_UP && ON_THE_WAY_CLAIM.matcher(lower).find()) {
            return ValidationResult.reject("CONTRADICTORY_NL_ON_THE_WAY");
        }
        if (actual != OrderStatus.PICKED_UP && PICKED_UP_CURRENT_CLAIM.matcher(lower).find()) {
            return ValidationResult.reject("CONTRADICTORY_NL_PICKED_UP");
        }
        if (actual != OrderStatus.ACCEPTED && PREPARING_CLAIM.matcher(lower).find()) {
            return ValidationResult.reject("CONTRADICTORY_NL_PREPARING");
        }
        if (actual != OrderStatus.PLACED && WAITING_ACCEPT_CLAIM.matcher(lower).find()) {
            return ValidationResult.reject("CONTRADICTORY_NL_WAITING_ACCEPT");
        }

        // 3. Payment claims
        if (snapshot.paymentStatus() != PaymentStatus.PAID
                && containsRegex(lower, "\\b(is paid|has been paid|payment succeeded|payment completed|already paid)\\b")) {
            return ValidationResult.reject("CONTRADICTORY_PAYMENT_PAID");
        }
        if (snapshot.paymentStatus() == PaymentStatus.PAID
                && containsRegex(lower, "\\b(payment failed|unpaid|not been paid)\\b")) {
            return ValidationResult.reject("CONTRADICTORY_PAYMENT_UNPAID");
        }

        // 4. Numeric ETA validation (must align with backend ETA within ±ETA_TOLERANCE_MINUTES)
        ValidationResult etaCheck = validateEtaClaims(lower, snapshot);
        if (!etaCheck.valid()) {
            return etaCheck;
        }

        return ValidationResult.accept();
    }

    private ValidationResult validateEtaClaims(String lower, SupportOrderSnapshot snapshot) {
        Matcher matcher = ETA_MINUTES_PATTERN.matcher(lower);
        if (!matcher.find()) {
            return ValidationResult.accept();
        }
        // Only treat minute mentions as ETA claims when the text discusses arrival/ETA/delivery timing
        if (!ETA_CONTEXT_PATTERN.matcher(lower).find()) {
            return ValidationResult.accept();
        }

        EtaPayload eta = snapshot.eta();
        if (snapshot.status().isTerminal() || eta == null) {
            return ValidationResult.reject("UNSUPPORTED_ETA_CLAIM");
        }

        matcher.reset();
        while (matcher.find()) {
            long claimedMinutes;
            try {
                claimedMinutes = Long.parseLong(matcher.group(1));
            } catch (NumberFormatException ex) {
                return ValidationResult.reject("INVALID_ETA_VALUE");
            }
            if (Math.abs(claimedMinutes - eta.minutes()) > ETA_TOLERANCE_MINUTES) {
                return ValidationResult.reject("CONTRADICTORY_ETA");
            }
        }
        return ValidationResult.accept();
    }

    private boolean mentionsExplicitStatusAsCurrent(String lower, OrderStatus otherStatus) {
        String name = otherStatus.name().toLowerCase(Locale.ROOT);
        String phrase = name.replace('_', ' ');

        if (containsRegex(lower, CURRENT_VERB_PREFIX + Pattern.quote(name) + "\\b")) {
            return true;
        }
        if (!phrase.equals(name) && containsRegex(lower, CURRENT_VERB_PREFIX + Pattern.quote(phrase) + "\\b")) {
            return true;
        }
        return false;
    }

    private boolean containsRegex(String text, String regex) {
        return Pattern.compile(regex).matcher(text).find();
    }

    public record ValidationResult(boolean valid, String reason) {
        public static ValidationResult accept() { return new ValidationResult(true, null); }
        public static ValidationResult reject(String reason) { return new ValidationResult(false, reason); }
    }
}
