package com.tomatolive.support.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.support.api.dto.CustomerDelayView;
import com.tomatolive.support.domain.OpsDelayAssessment;
import com.tomatolive.support.domain.SupportOrderSnapshot;
import com.tomatolive.tracking.api.dto.EtaPayload;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Request-scoped, strictly read-only tool executor.
 *
 * Security invariants:
 * - Verified orderId and customerId are pinned in Java context; LLM arguments CANNOT override them.
 * - Consolidated tool `get_rider_tracking` covers rider assignment, location, and ETA.
 * - `classify_delivery_delay` is ONLY exposed for delay-related questions.
 * - Tool outputs NEVER include customer/rider PII or internal operational diagnostics.
 */
@Component
public class SupportToolExecutor {

    public static final String TOOL_GET_ORDER_STATUS = "get_order_status";
    public static final String TOOL_GET_RIDER_TRACKING = "get_rider_tracking";
    public static final String TOOL_CLASSIFY_DELAY = "classify_delivery_delay";
    public static final String TOOL_LIST_RECENT_ORDERS = "list_recent_customer_orders";

    private final SupportOrderDataService dataService;
    private final DelayClassifier delayClassifier;
    private final OrderRepository orderRepository;
    private final ObjectMapper objectMapper;

    public SupportToolExecutor(
            SupportOrderDataService dataService,
            DelayClassifier delayClassifier,
            OrderRepository orderRepository,
            ObjectMapper objectMapper
    ) {
        this.dataService = dataService;
        this.delayClassifier = delayClassifier;
        this.orderRepository = orderRepository;
        this.objectMapper = objectMapper;
    }

    public Session newSession(UUID customerId, UUID verifiedOrderId, boolean delayAllowed, boolean allowListOrders, Instant now) {
        return new Session(customerId, verifiedOrderId, delayAllowed, allowListOrders, now);
    }

    public List<Map<String, Object>> toolSchemas(Session session) {
        List<Map<String, Object>> tools = new ArrayList<>();
        if (session.verifiedOrderId() != null) {
            tools.add(functionTool(
                    TOOL_GET_ORDER_STATUS,
                    "Retrieve the verified customer's order status, payment status, dispatch state, and status timeline.",
                    Map.of("type", "object", "properties", Map.of(), "additionalProperties", false)
            ));
            tools.add(functionTool(
                    TOOL_GET_RIDER_TRACKING,
                    "Retrieve rider assignment, latest rider location freshness, distance to destination, and current straight-line ETA.",
                    Map.of("type", "object", "properties", Map.of(), "additionalProperties", false)
            ));
            if (session.delayAllowed()) {
                tools.add(functionTool(
                        TOOL_CLASSIFY_DELAY,
                        "Classify whether the verified order is delayed using backend evidence and return a customer-safe explanation.",
                        Map.of("type", "object", "properties", Map.of(), "additionalProperties", false)
                ));
            }
        }
        if (session.allowListOrders()) {
            tools.add(functionTool(
                    TOOL_LIST_RECENT_ORDERS,
                    "List the authenticated customer's recent orders (up to 5).",
                    Map.of(
                            "type", "object",
                            "properties", Map.of(
                                    "limit", Map.of("type", "integer", "minimum", 1, "maximum", 5)
                            ),
                            "additionalProperties", false
                    )
            ));
        }
        return tools;
    }

    public String execute(Session session, String toolName, String rawArgumentsJson) {
        if (toolName == null || !isAllowedTool(session, toolName)) {
            return toJson(Map.of("error", "TOOL_NOT_ALLOWED"));
        }

        // Explicitly reject/ignore any unexpected override arguments such as order_id or customer_id
        JsonNode args = parseArguments(rawArgumentsJson);

        return switch (toolName) {
            case TOOL_GET_ORDER_STATUS -> executeOrderStatus(session);
            case TOOL_GET_RIDER_TRACKING -> executeRiderTracking(session);
            case TOOL_CLASSIFY_DELAY -> executeClassifyDelay(session);
            case TOOL_LIST_RECENT_ORDERS -> executeListRecentOrders(session, args);
            default -> toJson(Map.of("error", "TOOL_NOT_ALLOWED"));
        };
    }

    private boolean isAllowedTool(Session session, String toolName) {
        return switch (toolName) {
            case TOOL_GET_ORDER_STATUS, TOOL_GET_RIDER_TRACKING -> session.verifiedOrderId() != null;
            case TOOL_CLASSIFY_DELAY -> session.verifiedOrderId() != null && session.delayAllowed();
            case TOOL_LIST_RECENT_ORDERS -> session.allowListOrders();
            default -> false;
        };
    }

    private String executeOrderStatus(Session session) {
        SupportOrderSnapshot s = getOrLoadSnapshot(session);
        if (s == null) {
            return toJson(Map.of("error", "ORDER_NOT_FOUND"));
        }
        session.recordTool(TOOL_GET_ORDER_STATUS);
        List<Map<String, Object>> timeline = s.statusHistory().stream()
                .map(m -> Map.<String, Object>of(
                        "status", m.toStatus().name(),
                        "changed_at", m.changedAt().toString()
                ))
                .toList();

        Map<String, Object> paymentSummary = new LinkedHashMap<>();
        paymentSummary.put("status", s.paymentStatus().name());
        paymentSummary.put("has_failed_attempt", s.payment().anyFailedAttempt());
        if (s.payment().paidAt() != null) {
            paymentSummary.put("paid_at", s.payment().paidAt().toString());
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("order_id", s.orderId().toString());
        payload.put("status", s.status().name());
        payload.put("payment_status", s.paymentStatus().name());
        payload.put("dispatch_status", s.dispatchStatus().name());
        payload.put("created_at", s.orderCreatedAt().toString());
        payload.put("updated_at", s.orderUpdatedAt().toString());
        payload.put("status_timeline", timeline);
        payload.put("payment_summary", paymentSummary);
        payload.put("postgres_snapshot_at", s.pgReadAt().toString());
        return toJson(payload);
    }

    private String executeRiderTracking(Session session) {
        SupportOrderSnapshot s = getOrLoadSnapshot(session);
        if (s == null) {
            return toJson(Map.of("error", "ORDER_NOT_FOUND"));
        }
        session.recordTool(TOOL_GET_RIDER_TRACKING);

        SupportOrderSnapshot.RiderEvidence r = s.rider();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("order_id", s.orderId().toString());
        payload.put("assigned", r.assigned());
        if (r.assigned()) {
            payload.put("rider_label", "Assigned Rider");
            payload.put("rider_online", r.online());
            payload.put("location_fresh", r.locationFresh());
            if (r.locationRecordedAt() != null) {
                payload.put("location_recorded_at", r.locationRecordedAt().toString());
            }
            if (r.distanceToDestinationKm() != null) {
                payload.put("distance_to_destination_km", Math.round(r.distanceToDestinationKm() * 100.0) / 100.0);
            }
        }
        EtaPayload eta = s.eta();
        if (eta != null) {
            payload.put("eta", Map.of(
                    "seconds", eta.seconds(),
                    "minutes", eta.minutes(),
                    "source", eta.source(),
                    "calculated_at", eta.calculatedAt().toString()
            ));
        } else {
            payload.put("eta", null);
        }
        payload.put("location_checked_separately", true);
        return toJson(payload);
    }

    private String executeClassifyDelay(Session session) {
        SupportOrderSnapshot s = getOrLoadSnapshot(session);
        if (s == null) {
            return toJson(Map.of("error", "ORDER_NOT_FOUND"));
        }
        session.recordTool(TOOL_CLASSIFY_DELAY);
        DelayClassifier.ClassificationResult result = delayClassifier.classify(s, session.now());
        session.recordDelay(result.customerView(), result.opsAssessment());

        // Strictly customer-safe subset sent to the LLM (NO internal diagnostics, retry counts,
        // last_error, needs_attention, offer counts, or ops recommendations)
        CustomerDelayView cv = result.customerView();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("is_delayed", cv.delayed());
        payload.put("reason", cv.reason().name());
        payload.put("confidence", cv.confidence().name());
        payload.put("summary", cv.summary());
        payload.put("evaluated_at", cv.evaluatedAt().toString());
        return toJson(payload);
    }

    private String executeListRecentOrders(Session session, JsonNode args) {
        int limit = 5;
        if (args != null && args.has("limit") && args.get("limit").isInt()) {
            limit = Math.max(1, Math.min(5, args.get("limit").asInt()));
        }
        session.recordTool(TOOL_LIST_RECENT_ORDERS);
        List<Map<String, Object>> orders = orderRepository
                .findRecentOrderSummariesByCustomerId(session.customerId(), PageRequest.of(0, limit))
                .stream()
                .map(o -> Map.<String, Object>of(
                        "order_id", o.getOrderId().toString(),
                        "status", o.getStatus().name(),
                        "payment_status", o.getPaymentStatus().name(),
                        "created_at", o.getCreatedAt().toString()
                ))
                .toList();
        return toJson(Map.of("orders", orders));
    }

    public SupportOrderSnapshot getOrLoadSnapshot(Session session) {
        if (session.snapshotLoaded()) {
            return session.snapshot();
        }
        SupportOrderSnapshot loaded = dataService.loadSnapshot(session.verifiedOrderId(), session.now()).orElse(null);
        session.setSnapshot(loaded);
        return loaded;
    }

    private JsonNode parseArguments(String rawArgumentsJson) {
        if (rawArgumentsJson == null || rawArgumentsJson.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(rawArgumentsJson);
        } catch (Exception ex) {
            return objectMapper.createObjectNode();
        }
    }

    private Map<String, Object> functionTool(String name, String description, Map<String, Object> parameters) {
        return Map.of(
                "type", "function",
                "name", name,
                "description", description,
                "parameters", parameters
        );
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "{\"error\":\"SERIALIZATION_FAILED\"}";
        }
    }

    public static final class Session {
        private final UUID customerId;
        private final UUID verifiedOrderId;
        private final boolean delayAllowed;
        private final boolean allowListOrders;
        private final Instant now;
        private final Set<String> toolsUsed = new LinkedHashSet<>();

        private boolean snapshotLoaded;
        private SupportOrderSnapshot snapshot;
        private CustomerDelayView customerDelayView;
        private OpsDelayAssessment opsDelayAssessment;

        public Session(UUID customerId, UUID verifiedOrderId, boolean delayAllowed, boolean allowListOrders, Instant now) {
            this.customerId = customerId;
            this.verifiedOrderId = verifiedOrderId;
            this.delayAllowed = delayAllowed;
            this.allowListOrders = allowListOrders;
            this.now = now;
        }

        public UUID customerId() { return customerId; }
        public UUID verifiedOrderId() { return verifiedOrderId; }
        public boolean delayAllowed() { return delayAllowed; }
        public boolean allowListOrders() { return allowListOrders; }
        public Instant now() { return now; }
        public boolean snapshotLoaded() { return snapshotLoaded; }
        public SupportOrderSnapshot snapshot() { return snapshot; }
        public CustomerDelayView customerDelayView() { return customerDelayView; }
        public OpsDelayAssessment opsDelayAssessment() { return opsDelayAssessment; }
        public List<String> toolsUsed() { return List.copyOf(toolsUsed); }

        void setSnapshot(SupportOrderSnapshot snapshot) {
            this.snapshotLoaded = true;
            this.snapshot = snapshot;
        }

        void recordTool(String name) {
            toolsUsed.add(name);
        }

        void recordDelay(CustomerDelayView customerView, OpsDelayAssessment opsAssessment) {
            this.customerDelayView = customerView;
            this.opsDelayAssessment = opsAssessment;
        }
    }
}
