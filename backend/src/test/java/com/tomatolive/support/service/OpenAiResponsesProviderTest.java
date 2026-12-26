package com.tomatolive.support.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.tomatolive.order.domain.DispatchStatus;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.payment.domain.PaymentRecordStatus;
import com.tomatolive.support.config.SupportConfig;
import com.tomatolive.support.config.SupportProperties;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import com.tomatolive.support.service.provider.MockSupportLlmProvider;
import com.tomatolive.support.service.provider.OpenAiResponsesProvider;
import com.tomatolive.support.service.provider.SupportProviderException;
import com.tomatolive.tracking.api.dto.EtaPayload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OpenAiResponsesProviderTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private HttpServer server;
    private ObjectMapper objectMapper;
    private SupportToolExecutor toolExecutor;
    private UUID orderId;
    private UUID customerId;
    private UUID riderId;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        SupportOrderDataService dataService = mock(SupportOrderDataService.class);
        OrderRepository orderRepository = mock(OrderRepository.class);
        orderId = UUID.randomUUID();
        customerId = UUID.randomUUID();
        riderId = UUID.randomUUID();

        SupportOrderSnapshot snapshot = new SupportOrderSnapshot(
                orderId, UUID.randomUUID(), OrderStatus.READY, PaymentStatus.PAID, DispatchStatus.SEARCHING,
                NOW.minusSeconds(300), NOW, new BigDecimal("17.385"), new BigDecimal("78.486"),
                new BigDecimal("17.405"), new BigDecimal("78.506"),
                List.of(),
                new SupportOrderSnapshot.PaymentEvidence(1, PaymentRecordStatus.SUCCEEDED, NOW.minusSeconds(300), NOW.minusSeconds(290), null, false, 1, 0),
                null, Map.of(),
                new SupportOrderSnapshot.RiderEvidence(riderId, true, true, "REDIS_LIVE",
                        new BigDecimal("17.391111"), new BigDecimal("78.491111"), NOW.minusSeconds(5), 5L, true, 1.4),
                new EtaPayload(600L, 10L, "HAVERSINE", NOW), 400.0, NOW, NOW, true
        );
        when(dataService.loadSnapshot(eq(orderId), any())).thenReturn(Optional.of(snapshot));
        toolExecutor = new SupportToolExecutor(dataService, new DelayClassifier(new SupportProperties("MOCK", 4, 8, null, null, null)), orderRepository, objectMapper);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void statelessFunctionCallingPreservesOutputItemsCallIdRedactsPiiAndOmitsSecretFromBody() {
        List<String> rawRequests = new ArrayList<>();
        List<JsonNode> receivedRequests = new ArrayList<>();
        AtomicInteger count = new AtomicInteger();

        server.createContext("/v1/responses", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            rawRequests.add(reqBody);
            receivedRequests.add(objectMapper.readTree(reqBody));
            String resp;
            if (count.incrementAndGet() == 1) {
                resp = """
                        {
                          "id": "resp_1",
                          "usage": {"input_tokens": 50, "output_tokens": 20},
                          "output": [
                            {"type": "reasoning", "id": "rs_abc", "summary": []},
                            {"type": "function_call", "id": "fc_1", "call_id": "call_xyz", "name": "get_rider_tracking", "arguments": "{}"}
                          ]
                        }
                        """;
            } else {
                resp = """
                        {
                          "id": "resp_2",
                          "usage": {"input_tokens": 80, "output_tokens": 18},
                          "output": [
                            {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "Your order is currently READY."}]}
                          ]
                        }
                        """;
            }
            sendJson(exchange, 200, resp);
        });
        server.start();

        SupportProperties props = new SupportProperties(
                "OPENAI", 4, 8,
                new SupportProperties.OpenAiProperties(baseUrl, "sk-test-secret", "o4-mini", 2000, 3000, 5000, 300, 0.2),
                null, null
        );
        OpenAiResponsesProvider provider = new OpenAiResponsesProvider(props, toolExecutor, objectMapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        var session = toolExecutor.newSession(customerId, orderId, false, false, NOW);

        var result = provider.answer("Where is my order? email alice@example.com phone +91 9876543210", SupportIntentDetector.QuestionIntent.STATUS, session);
        assertThat(result.providerName()).isEqualTo("OPENAI");
        assertThat(receivedRequests).hasSize(2);

        // First request checks: stateless, omits temperature for o4-mini, redacts PII, no API key in body
        assertThat(receivedRequests.get(0).path("store").asBoolean()).isFalse();
        assertThat(receivedRequests.get(0).has("previous_response_id")).isFalse();
        assertThat(receivedRequests.get(0).has("temperature")).isFalse();
        assertThat(rawRequests.get(0))
                .doesNotContain("sk-test-secret")
                .doesNotContain("alice@example.com")
                .doesNotContain("9876543210")
                .contains("[REDACTED_EMAIL]")
                .contains("[REDACTED_PHONE]");

        // Second request preserves reasoning + function_call + matching call_id function_call_output, NO rider ID / raw coords
        JsonNode input2 = receivedRequests.get(1).path("input");
        assertThat(input2).hasSize(4);
        assertThat(input2.get(1).path("type").asText()).isEqualTo("reasoning");
        assertThat(input2.get(1).path("id").asText()).isEqualTo("rs_abc");
        assertThat(input2.get(2).path("call_id").asText()).isEqualTo("call_xyz");
        assertThat(input2.get(3).path("type").asText()).isEqualTo("function_call_output");
        assertThat(input2.get(3).path("call_id").asText()).isEqualTo("call_xyz");
        assertThat(rawRequests.get(1))
                .doesNotContain(riderId.toString())
                .doesNotContain("17.391111")
                .doesNotContain("78.491111")
                .doesNotContain("sk-test-secret");
    }

    @Test
    void handles429And403AndInvalidJsonAndEmptyOutput() {
        AtomicInteger scenario = new AtomicInteger();
        server.createContext("/v1/responses", exchange -> {
            switch (scenario.get()) {
                case 0 -> sendJson(exchange, 429, "{\"error\":\"rate limit\"}");
                case 1 -> sendJson(exchange, 403, "{\"error\":\"forbidden sk-secret\"}");
                case 2 -> sendJson(exchange, 200, "not-valid-json{{{");
                default -> sendJson(exchange, 200, "{\"output\":[]}");
            }
        });
        server.start();

        OpenAiResponsesProvider provider = newProvider("gpt-4.1-mini", 4, 8, 5000);
        assertCode(provider, scenario, 0, "OPENAI_RATE_LIMITED");
        assertCode(provider, scenario, 1, "OPENAI_CREDENTIALS_REJECTED");
        assertCode(provider, scenario, 2, "OPENAI_IO_ERROR");
        assertCode(provider, scenario, 3, "INVALID_RESPONSE");
    }

    @Test
    void retriesOnceOn502ThenFailsWith503HttpError() {
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/v1/responses", exchange -> {
            int n = calls.incrementAndGet();
            sendJson(exchange, n == 1 ? 502 : 503, "{\"error\":\"upstream\"}");
        });
        server.start();

        OpenAiResponsesProvider provider = newProvider("gpt-4.1-mini", 4, 8, 5000);
        var session = toolExecutor.newSession(customerId, orderId, false, false, NOW);
        assertThatThrownBy(() -> provider.answer("Where is my order?", SupportIntentDetector.QuestionIntent.STATUS, session))
                .isInstanceOf(SupportProviderException.class)
                .extracting(ex -> ((SupportProviderException) ex).getCode())
                .isEqualTo("OPENAI_HTTP_ERROR");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void enforcesToolRoundCallLimitAndRejectsUngroundedAnswer() {
        AtomicInteger mode = new AtomicInteger();
        server.createContext("/v1/responses", exchange -> {
            if (mode.get() == 0) {
                sendJson(exchange, 200, """
                        {"output":[{"type":"function_call","call_id":"c1","name":"get_order_status","arguments":"{}"}]}
                        """);
            } else if (mode.get() == 1) {
                sendJson(exchange, 200, """
                        {"output":[
                          {"type":"function_call","call_id":"c1","name":"get_order_status","arguments":"{}"},
                          {"type":"function_call","call_id":"c2","name":"get_rider_tracking","arguments":"{}"}
                        ]}
                        """);
            } else {
                sendJson(exchange, 200, """
                        {"output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Guessed answer"}]}]}
                        """);
            }
        });
        server.start();

        mode.set(0);
        OpenAiResponsesProvider roundLimited = newProvider("gpt-4.1-mini", 2, 8, 5000);
        assertThatThrownBy(() -> roundLimited.answer("Where is my order?", SupportIntentDetector.QuestionIntent.STATUS,
                toolExecutor.newSession(customerId, orderId, false, false, NOW)))
                .isInstanceOf(SupportProviderException.class)
                .extracting(ex -> ((SupportProviderException) ex).getCode())
                .isEqualTo("TOOL_ROUND_LIMIT");

        mode.set(1);
        OpenAiResponsesProvider callLimited = newProvider("gpt-4.1-mini", 4, 1, 5000);
        assertThatThrownBy(() -> callLimited.answer("Where is my order?", SupportIntentDetector.QuestionIntent.STATUS,
                toolExecutor.newSession(customerId, orderId, false, false, NOW)))
                .isInstanceOf(SupportProviderException.class)
                .extracting(ex -> ((SupportProviderException) ex).getCode())
                .isEqualTo("TOOL_CALL_LIMIT");

        mode.set(2);
        OpenAiResponsesProvider ungrounded = newProvider("gpt-4.1-mini", 4, 8, 5000);
        assertThatThrownBy(() -> ungrounded.answer("Where is my order?", SupportIntentDetector.QuestionIntent.STATUS,
                toolExecutor.newSession(customerId, orderId, false, false, NOW)))
                .isInstanceOf(SupportProviderException.class)
                .extracting(ex -> ((SupportProviderException) ex).getCode())
                .isEqualTo("UNGROUNDED_ANSWER");
    }

    @Test
    void runtime401ThrowsSanitizedProviderExceptionWithoutLeakingKey() {
        server.createContext("/v1/responses", exchange ->
                sendJson(exchange, 401, "{\"error\":\"bad key sk-super-secret\"}"));
        server.start();

        OpenAiResponsesProvider provider = newProvider("gpt-4.1-mini", 4, 8, 5000);
        var session = toolExecutor.newSession(customerId, orderId, false, false, NOW);

        assertThatThrownBy(() -> provider.answer("Where is my order?", SupportIntentDetector.QuestionIntent.STATUS, session))
                .isInstanceOf(SupportProviderException.class)
                .hasMessageNotContaining("sk-super-secret")
                .extracting(ex -> ((SupportProviderException) ex).getCode())
                .isEqualTo("OPENAI_CREDENTIALS_REJECTED");
    }

    @Test
    void totalDeadlineAbortsSlowMultiRoundInteraction() {
        server.createContext("/v1/responses", exchange -> {
            try {
                Thread.sleep(700);
            } catch (InterruptedException ignored) {
            }
            sendJson(exchange, 200, "{}");
        });
        server.start();

        OpenAiResponsesProvider provider = newProvider("gpt-4.1-mini", 4, 8, 300);
        var session = toolExecutor.newSession(customerId, orderId, false, false, NOW);

        assertThatThrownBy(() -> provider.answer("Where is my order?", SupportIntentDetector.QuestionIntent.STATUS, session))
                .isInstanceOf(SupportProviderException.class)
                .extracting(ex -> ((SupportProviderException) ex).getCode())
                .isEqualTo("OPENAI_TIMEOUT");
    }

    @Test
    void startupFailsWhenOpenAiModeMissingKeyOrModel() {
        SupportConfig config = new SupportConfig();
        MockSupportLlmProvider mockProvider = mock(MockSupportLlmProvider.class);
        SupportPiiRedactor redactor = new SupportPiiRedactor();

        SupportProperties missingModel = new SupportProperties(
                "OPENAI", 4, 8,
                new SupportProperties.OpenAiProperties("https://api.openai.com", "sk-key", "", 2000, 3000, 5000, 300, null),
                null, null
        );
        assertThatThrownBy(() -> config.supportLlmProvider(missingModel, toolExecutor, mockProvider, redactor, objectMapper))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OPENAI_MODEL");

        SupportProperties missingKey = new SupportProperties(
                "OPENAI", 4, 8,
                new SupportProperties.OpenAiProperties("https://api.openai.com", "", "gpt-4.1-mini", 2000, 3000, 5000, 300, null),
                null, null
        );
        assertThatThrownBy(() -> config.supportLlmProvider(missingKey, toolExecutor, mockProvider, redactor, objectMapper))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OPENAI_API_KEY");
    }

    private OpenAiResponsesProvider newProvider(String model, int maxRounds, int maxCalls, int totalTimeoutMs) {
        SupportProperties props = new SupportProperties(
                "OPENAI", maxRounds, maxCalls,
                new SupportProperties.OpenAiProperties(baseUrl, "sk-super-secret", model, 2000, 5000, totalTimeoutMs, 300, null),
                null, null
        );
        return new OpenAiResponsesProvider(props, toolExecutor, objectMapper, HttpClient.newHttpClient());
    }

    private void assertCode(OpenAiResponsesProvider provider, AtomicInteger scenario, int value, String expectedCode) {
        scenario.set(value);
        assertThatThrownBy(() -> provider.answer("Where is my order?", SupportIntentDetector.QuestionIntent.STATUS,
                toolExecutor.newSession(customerId, orderId, false, false, NOW)))
                .isInstanceOf(SupportProviderException.class)
                .hasMessageNotContaining("sk-super-secret")
                .extracting(ex -> ((SupportProviderException) ex).getCode())
                .isEqualTo(expectedCode);
    }

    private void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
