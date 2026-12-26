package com.tomatolive.support.service.provider;

import com.tomatolive.support.service.SupportIntentDetector;
import com.tomatolive.support.service.SupportToolExecutor;

public interface SupportLlmProvider {

    String providerName();

    SupportLlmResult answer(
            String question,
            SupportIntentDetector.QuestionIntent intent,
            SupportToolExecutor.Session session
    );
}
