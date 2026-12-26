package com.tomatolive.support.service;

import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.User;
import com.tomatolive.identity.domain.UserStatus;
import com.tomatolive.identity.repository.UserRepository;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.support.api.dto.SupportAskRequest;
import com.tomatolive.support.api.dto.SupportAskResponse;
import com.tomatolive.support.domain.OpsDelayAssessment;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import com.tomatolive.support.service.provider.MockSupportLlmProvider;
import com.tomatolive.support.service.provider.SupportLlmProvider;
import com.tomatolive.support.service.provider.SupportLlmResult;
import com.tomatolive.support.service.provider.SupportProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Orchestrates authenticated, read-only, tool-grounded customer support queries.
 *
 * Enforces:
 * 1. Fresh DB verification of ACTIVE status and email_verified=true (never stale JWT claims).
 * 2. Per-customer rate limiting (Redis atomic window, degraded per-instance fallback).
 * 3. Ownership verification BEFORE any LLM call.
 * 4. Explicit order-selection response when multiple active orders exist and order_id is omitted.
 * 5. Authoritative metadata + answer validation so unsupported/contradictory LLM prose is rejected.
 * 6. Strict separation between customer-safe HTTP JSON and internal OpsDelayAssessment logs.
 */
@Service
public class SupportChatService {

    public static final String PROVIDER_LOCAL = "LOCAL";

    private static final Logger log = LoggerFactory.getLogger(SupportChatService.class);
    private static final Logger opsLog = LoggerFactory.getLogger("com.tomatolive.support.ops");

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final SupportRateLimiter rateLimiter;
    private final SupportIntentDetector intentDetector;
    private final SupportToolExecutor toolExecutor;
    private final SupportLlmProvider primaryProvider;
    private final MockSupportLlmProvider mockFallbackProvider;
    private final SupportAnswerValidator answerValidator;
    private final SupportAnswerFormatter answerFormatter;
    private final Clock clock;

    @Autowired
    public SupportChatService(
            UserRepository userRepository,
            OrderRepository orderRepository,
            SupportRateLimiter rateLimiter,
            SupportIntentDetector intentDetector,
            SupportToolExecutor toolExecutor,
            @Qualifier("supportLlmProvider") SupportLlmProvider primaryProvider,
            MockSupportLlmProvider mockFallbackProvider,
            SupportAnswerValidator answerValidator,
            SupportAnswerFormatter answerFormatter
    ) {
        this(
                userRepository,
                orderRepository,
                rateLimiter,
                intentDetector,
                toolExecutor,
                primaryProvider,
                mockFallbackProvider,
                answerValidator,
                answerFormatter,
                Clock.systemUTC()
        );
    }

    SupportChatService(
            UserRepository userRepository,
            OrderRepository orderRepository,
            SupportRateLimiter rateLimiter,
            SupportIntentDetector intentDetector,
            SupportToolExecutor toolExecutor,
            @Qualifier("supportLlmProvider") SupportLlmProvider primaryProvider,
            MockSupportLlmProvider mockFallbackProvider,
            SupportAnswerValidator answerValidator,
            SupportAnswerFormatter answerFormatter,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.orderRepository = orderRepository;
        this.rateLimiter = rateLimiter;
        this.intentDetector = intentDetector;
        this.toolExecutor = toolExecutor;
        this.primaryProvider = primaryProvider;
        this.mockFallbackProvider = mockFallbackProvider;
        this.answerValidator = answerValidator;
        this.answerFormatter = answerFormatter;
        this.clock = clock;
    }

    public SupportAskResponse ask(AuthenticatedUser principal, SupportAskRequest request) {
        if (principal == null || principal.customerId() == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Customer profile required.");
        }

        // 1. Fresh PostgreSQL verification of ACTIVE status & email_verified (not stale JWT claims)
        User currentUser = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "User account no longer exists."));
        if (currentUser.getStatus() == UserStatus.SUSPENDED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_SUSPENDED", "This account has been suspended.");
        }
        if (currentUser.getStatus() != UserStatus.ACTIVE || !currentUser.isEmailVerified()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "EMAIL_VERIFICATION_REQUIRED",
                    "Please verify your email address before using AI support."
            );
        }

        Instant now = Instant.now(clock);

        // 2. Per-customer rate limit
        rateLimiter.checkAllowed(principal.customerId(), now);

        String question = request.question().trim();
        SupportIntentDetector.QuestionIntent intent = intentDetector.classify(question);

        // 3. Verify ownership first when order_id is explicitly provided (never leak existence across customers).
        //    For OUT_OF_SCOPE requests, refuse immediately with provider=LOCAL before prompting for order selection.
        final UUID targetOrderId;
        final boolean allowListOrders = request.orderId() == null;
        try {
            if (request.orderId() != null) {
                OrderRepository.OrderOwnerProjection owner = orderRepository.findOrderOwnerById(request.orderId())
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found."));
                if (!owner.getCustomerUserId().equals(principal.userId())) {
                    throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You do not have access to this order.");
                }
                if (intent == SupportIntentDetector.QuestionIntent.OUT_OF_SCOPE) {
                    return outOfScopeResponse(owner.getOrderId(), now);
                }
                targetOrderId = owner.getOrderId();
            } else {
                if (intent == SupportIntentDetector.QuestionIntent.OUT_OF_SCOPE) {
                    return outOfScopeResponse(null, now);
                }
                List<OrderRepository.CustomerOrderSummaryRow> active = orderRepository
                        .findActiveOrderSummariesByCustomerId(principal.customerId());
                if (active.size() > 1) {
                    List<SupportAskResponse.CandidateOrderView> candidates = active.stream()
                            .map(o -> new SupportAskResponse.CandidateOrderView(
                                    o.getOrderId(),
                                    o.getStatus(),
                                    o.getPaymentStatus(),
                                    o.getCreatedAt(),
                                    o.getUpdatedAt()
                            ))
                            .toList();
                    return new SupportAskResponse(
                            "You have multiple active orders. Please specify which order_id you are asking about.",
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            true,
                            candidates,
                            true,
                            PROVIDER_LOCAL,
                            List.of(),
                            now
                    );
                } else if (active.size() == 1) {
                    targetOrderId = active.get(0).getOrderId();
                } else {
                    List<OrderRepository.CustomerOrderSummaryRow> recent = orderRepository
                            .findRecentOrderSummariesByCustomerId(principal.customerId(), PageRequest.of(0, 1));
                    if (recent.isEmpty()) {
                        return new SupportAskResponse(
                                "I could not find any orders on your account yet.",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                false,
                                null,
                                false,
                                PROVIDER_LOCAL,
                                List.of(),
                                now
                        );
                    }
                    targetOrderId = recent.get(0).getOrderId();
                }
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("event=SUPPORT_DB_ERROR phase=ORDER_RESOLUTION type={}", ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SUPPORT_DATA_UNAVAILABLE",
                    "Order information is temporarily unavailable. Please try again shortly."
            );
        }

        boolean delayAllowed = intent == SupportIntentDetector.QuestionIntent.DELAY;
        SupportToolExecutor.Session session = toolExecutor.newSession(
                principal.customerId(),
                targetOrderId,
                delayAllowed,
                allowListOrders,
                now
        );

        // 5. Execute primary provider with deterministic FALLBACK_LOCAL on provider outage
        SupportLlmResult result;
        try {
            result = primaryProvider.answer(question, intent, session);
        } catch (SupportProviderException ex) {
            log.warn("event=SUPPORT_PROVIDER_FALLBACK code={}", ex.getCode());
            result = runFallbackSafe(intent, session);
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("event=SUPPORT_DB_ERROR phase=PROVIDER_EXECUTION type={}", ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SUPPORT_DATA_UNAVAILABLE",
                    "Order information is temporarily unavailable. Please try again shortly."
            );
        }

        SupportOrderSnapshot snapshot;
        try {
            snapshot = toolExecutor.getOrLoadSnapshot(session);
        } catch (RuntimeException ex) {
            log.error("event=SUPPORT_DB_ERROR phase=SNAPSHOT_LOAD type={}", ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SUPPORT_DATA_UNAVAILABLE",
                    "Order information is temporarily unavailable. Please try again shortly."
            );
        }

        if (snapshot == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found.");
        }

        // 6. Validate LLM wording against verified backend evidence
        String finalAnswer = result.answer();
        String finalProvider = result.providerName();
        boolean grounded = result.grounded();
        if (MockSupportLlmProvider.PROVIDER_MOCK.equals(finalProvider) == false
                && MockSupportLlmProvider.PROVIDER_FALLBACK.equals(finalProvider) == false) {
            SupportAnswerValidator.ValidationResult validation = answerValidator.validate(finalAnswer, snapshot);
            if (!validation.valid()) {
                log.warn("event=SUPPORT_LLM_ANSWER_REJECTED reason={}", validation.reason());
                finalAnswer = (delayAllowed && session.customerDelayView() != null)
                        ? answerFormatter.formatDelayAnswer(snapshot, session.customerDelayView())
                        : answerFormatter.formatStatusAnswer(snapshot);
                finalProvider = MockSupportLlmProvider.PROVIDER_FALLBACK;
                grounded = true;
            }
        }

        // 7. Emit internal OpsDelayAssessment to structured ops log (NEVER returned to customer)
        if (session.opsDelayAssessment() != null) {
            logOpsAssessment(session.opsDelayAssessment());
        }

        return new SupportAskResponse(
                finalAnswer,
                snapshot.orderId(),
                snapshot.status(),
                snapshot.paymentStatus(),
                snapshot.dispatchStatus(),
                snapshot.eta(),
                delayAllowed ? session.customerDelayView() : null,
                null,
                null,
                grounded,
                finalProvider,
                session.toolsUsed(),
                snapshot.pgReadAt()
        );
    }

    private SupportAskResponse outOfScopeResponse(UUID orderId, Instant now) {
        return new SupportAskResponse(
                "I can only help with read-only questions about your order status, live tracking, ETA, and delays. I cannot modify orders, process refunds, or share internal information.",
                orderId,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                PROVIDER_LOCAL,
                List.of(),
                now
        );
    }

    private SupportLlmResult runFallbackSafe(
            SupportIntentDetector.QuestionIntent intent,
            SupportToolExecutor.Session session
    ) {
        try {
            return mockFallbackProvider.fallbackAnswer(intent, session);
        } catch (RuntimeException ex) {
            log.error("event=SUPPORT_DB_ERROR phase=FALLBACK type={}", ex.getClass().getSimpleName());
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SUPPORT_DATA_UNAVAILABLE",
                    "Order information is temporarily unavailable. Please try again shortly."
            );
        }
    }

    private void logOpsAssessment(OpsDelayAssessment ops) {
        opsLog.info(
                "event=ORDER_DELAY_CLASSIFIED order_id={} rider_id={} delayed={} primary_reason={} secondary_reasons={} confidence={} severity={} metrics={} evidence={} recommended_action_ops={} evaluated_at={}",
                ops.orderId(),
                ops.riderId(),
                ops.delayed(),
                ops.primaryReason(),
                ops.secondaryReasons(),
                ops.confidence(),
                ops.severity(),
                ops.metrics(),
                ops.evidence(),
                ops.recommendedActionOps(),
                ops.evaluatedAt()
        );
    }
}
