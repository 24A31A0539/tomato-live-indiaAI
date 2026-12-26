package com.tomatolive.tracking.api;

import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.tracking.service.OrderTrackingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Tracking", description = "Live order tracking via Server-Sent Events (SSE).")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
public class OrderTrackingController {

    public static final String LAST_EVENT_ID_HEADER = "Last-Event-ID";

    private final OrderTrackingService orderTrackingService;

    public OrderTrackingController(OrderTrackingService orderTrackingService) {
        this.orderTrackingService = orderTrackingService;
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Stream live order status, rider assignment, GPS location, and ETA via SSE")
    public SseEmitter trackOrder(
            @AuthenticationPrincipal AuthenticatedUser customer,
            @PathVariable UUID id,
            @RequestHeader(value = LAST_EVENT_ID_HEADER, required = false) String lastEventId,
            HttpServletResponse response
    ) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return orderTrackingService.openStream(customer, id, lastEventId);
    }
}
