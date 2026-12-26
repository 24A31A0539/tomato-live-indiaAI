package com.tomatolive.order.api;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.api.dto.OrderResponse;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.service.OrderStatusService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/restaurant/orders")
@Tag(name = "Restaurant Orders", description = "Restaurant owner order queue and order details.")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
public class RestaurantOrderController {

    private final OrderStatusService orderStatusService;

    public RestaurantOrderController(OrderStatusService orderStatusService) {
        this.orderStatusService = orderStatusService;
    }

    @GetMapping
    @Operation(summary = "List orders belonging to the authenticated owner's restaurant")
    public ResponseEntity<PageResponse<OrderResponse>> listOrders(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) PaymentStatus paymentStatus,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(
                orderStatusService.listRestaurantOrders(owner.userId(), status, paymentStatus, page, size)
        );
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get details of a single order belonging to the authenticated owner's restaurant")
    public ResponseEntity<OrderResponse> getOrder(
            @AuthenticationPrincipal AuthenticatedUser owner,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(orderStatusService.getRestaurantOrder(owner.userId(), id));
    }
}
