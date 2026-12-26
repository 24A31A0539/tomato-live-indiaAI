package com.tomatolive.support.service.provider;

import com.tomatolive.support.domain.SupportOrderSnapshot;
import com.tomatolive.support.service.SupportAnswerFormatter;
import com.tomatolive.support.service.SupportIntentDetector;
import com.tomatolive.support.service.SupportToolExecutor;
import org.springframework.stereotype.Component;

/**
 * Deterministic zero-cost provider used when SUPPORT_PROVIDER=MOCK and reused as
 * FALLBACK_LOCAL whenever the external OpenAI provider fails or its wording is rejected.
 * Executes the exact same read-only backend tools against live PostgreSQL + Redis.
 */
@Component
public class MockSupportLlmProvider implements SupportLlmProvider {

    public static final String PROVIDER_MOCK = "MOCK";
    public static final String PROVIDER_FALLBACK = "FALLBACK_LOCAL";

    private final SupportToolExecutor toolExecutor;
    private final SupportAnswerFormatter formatter;

    public MockSupportLlmProvider(SupportToolExecutor toolExecutor, SupportAnswerFormatter formatter) {
        this.toolExecutor = toolExecutor;
        this.formatter = formatter;
    }

    @Override
    public String providerName() {
        return PROVIDER_MOCK;
    }

    @Override
    public SupportLlmResult answer(
            String question,
            SupportIntentDetector.QuestionIntent intent,
            SupportToolExecutor.Session session
    ) {
        return generate(intent, session, PROVIDER_MOCK);
    }

    public SupportLlmResult fallbackAnswer(
            SupportIntentDetector.QuestionIntent intent,
            SupportToolExecutor.Session session
    ) {
        return generate(intent, session, PROVIDER_FALLBACK);
    }

    private SupportLlmResult generate(
            SupportIntentDetector.QuestionIntent intent,
            SupportToolExecutor.Session session,
            String label
    ) {
        if (session.verifiedOrderId() == null) {
            return new SupportLlmResult(
                    "I could not find an order to check. Please place an order or specify a valid order ID.",
                    label,
                    false
            );
        }

        // Execute real read-only tools so EvidenceCollector and tools_used reflect live data
        toolExecutor.execute(session, SupportToolExecutor.TOOL_GET_ORDER_STATUS, "{}");
        toolExecutor.execute(session, SupportToolExecutor.TOOL_GET_RIDER_TRACKING, "{}");
        if (intent == SupportIntentDetector.QuestionIntent.DELAY && session.delayAllowed()) {
            toolExecutor.execute(session, SupportToolExecutor.TOOL_CLASSIFY_DELAY, "{}");
        }

        SupportOrderSnapshot snapshot = session.snapshot();
        if (snapshot == null) {
            return new SupportLlmResult(
                    "I could not verify the details of this order right now. Please check live tracking.",
                    label,
                    false
            );
        }

        String text = (intent == SupportIntentDetector.QuestionIntent.DELAY && session.customerDelayView() != null)
                ? formatter.formatDelayAnswer(snapshot, session.customerDelayView())
                : formatter.formatStatusAnswer(snapshot);

        return new SupportLlmResult(text, label, true);
    }
}
