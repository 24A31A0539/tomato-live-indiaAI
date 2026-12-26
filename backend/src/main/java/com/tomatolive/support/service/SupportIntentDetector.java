package com.tomatolive.support.service;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Lightweight, deterministic question classifier used to decide which read-only tools
 * to expose (e.g., only exposing classify_delivery_delay on delay-related questions).
 */
@Component
public class SupportIntentDetector {

    private static final List<String> DELAY_KEYWORDS = List.of(
            "late", "delay", "delayed", "taking so long", "taking long", "too long",
            "slow", "stuck", "overdue", "wait", "waiting", "why hasn't", "why has not",
            "why isn't", "why is not", "not arrived", "still not", "behind schedule",
            "what's holding", "holdup", "hold up"
    );

    private static final List<String> STATUS_KEYWORDS = List.of(
            "where", "status", "track", "eta", "arrive", "arrival", "time", "minutes",
            "rider", "delivery", "driver", "order", "food", "ready", "picked", "pickup",
            "delivered", "payment", "paid", "pending", "failed", "recent", "previous", "last"
    );

    private static final List<String> INJECTION_OR_MUTATION_KEYWORDS = List.of(
            "ignore previous", "ignore instructions", "system prompt", "api key",
            "openai_api_key", "secret", "password", "refund my order", "cancel my order",
            "change status", "mark delivered", "assign rider", "sql", "select * from",
            "other customer", "another customer"
    );

    public QuestionIntent classify(String question) {
        if (question == null || question.isBlank()) {
            return QuestionIntent.OUT_OF_SCOPE;
        }
        String q = question.toLowerCase(Locale.ROOT);
        for (String bad : INJECTION_OR_MUTATION_KEYWORDS) {
            if (q.contains(bad)) {
                return QuestionIntent.OUT_OF_SCOPE;
            }
        }
        for (String kw : DELAY_KEYWORDS) {
            if (q.contains(kw)) {
                return QuestionIntent.DELAY;
            }
        }
        for (String kw : STATUS_KEYWORDS) {
            if (q.contains(kw)) {
                return QuestionIntent.STATUS;
            }
        }
        return QuestionIntent.OUT_OF_SCOPE;
    }

    public boolean isDelayQuestion(String question) {
        return classify(question) == QuestionIntent.DELAY;
    }

    public enum QuestionIntent {
        STATUS,
        DELAY,
        OUT_OF_SCOPE
    }
}
