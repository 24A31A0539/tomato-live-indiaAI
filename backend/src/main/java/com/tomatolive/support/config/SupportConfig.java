package com.tomatolive.support.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.support.service.SupportPiiRedactor;
import com.tomatolive.support.service.SupportToolExecutor;
import com.tomatolive.support.service.provider.MockSupportLlmProvider;
import com.tomatolive.support.service.provider.OpenAiResponsesProvider;
import com.tomatolive.support.service.provider.SupportLlmProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
@EnableConfigurationProperties(SupportProperties.class)
public class SupportConfig {

    @Bean
    @Primary
    public SupportLlmProvider supportLlmProvider(
            SupportProperties properties,
            SupportToolExecutor toolExecutor,
            MockSupportLlmProvider mockProvider,
            SupportPiiRedactor piiRedactor,
            ObjectMapper objectMapper
    ) {
        String mode = properties.resolvedProvider();
        if ("OPENAI".equals(mode)) {
            SupportProperties.OpenAiProperties cfg = properties.resolvedOpenAi();
            if (cfg.apiKey() == null || cfg.apiKey().isBlank()) {
                throw new IllegalStateException("OPENAI_API_KEY must be set when SUPPORT_PROVIDER=OPENAI.");
            }
            if (cfg.model() == null || cfg.model().isBlank()) {
                throw new IllegalStateException("OPENAI_MODEL must be explicitly set when SUPPORT_PROVIDER=OPENAI.");
            }
            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(cfg.resolvedConnectTimeoutMs()))
                    .build();
            return new OpenAiResponsesProvider(properties, toolExecutor, objectMapper, httpClient, piiRedactor);
        }
        if (!"MOCK".equals(mode)) {
            throw new IllegalStateException("Unsupported SUPPORT_PROVIDER value: " + mode + " (expected MOCK or OPENAI).");
        }
        return mockProvider;
    }
}
