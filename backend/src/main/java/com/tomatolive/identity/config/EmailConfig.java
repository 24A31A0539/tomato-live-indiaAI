package com.tomatolive.identity.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.identity.service.BrevoEmailVerificationSender;
import com.tomatolive.identity.service.EmailVerificationSender;
import com.tomatolive.identity.service.NoOpEmailVerificationSender;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Executor;

@Configuration
@EnableAsync
@EnableConfigurationProperties(EmailProperties.class)
public class EmailConfig {

    @Bean(name = "emailVerificationExecutor")
    public Executor emailVerificationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("email-verify-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }

    @Bean
    public EmailVerificationSender emailVerificationSender(EmailProperties properties, ObjectMapper objectMapper) {
        String provider = properties.resolvedProvider();
        if ("BREVO".equals(provider)) {
            EmailProperties.BrevoProperties cfg = properties.resolvedBrevo();
            if (cfg.apiKey() == null || cfg.apiKey().isBlank()) {
                throw new IllegalStateException("BREVO_API_KEY must be set when EMAIL_PROVIDER=BREVO.");
            }
            if (cfg.senderEmail() == null || cfg.senderEmail().isBlank()) {
                throw new IllegalStateException("BREVO_SENDER_EMAIL must be set when EMAIL_PROVIDER=BREVO.");
            }
            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(cfg.resolvedConnectTimeoutMs()))
                    .build();
            return new BrevoEmailVerificationSender(properties, objectMapper, httpClient);
        }
        if (!"DISABLED".equals(provider)) {
            throw new IllegalStateException("Unsupported EMAIL_PROVIDER value: " + provider + " (expected DISABLED or BREVO).");
        }
        return new NoOpEmailVerificationSender();
    }
}
