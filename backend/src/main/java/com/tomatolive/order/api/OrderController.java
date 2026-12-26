package com.tomatolive.order.api;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.common.error.ApiException;
import com.tomatolive.identity.domain.RoleName;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.api.dto.CancelOrderRequest;
import com.tomatolive.order.api.dto.CreateOrderRequest;
import com.tomatolive.order.api.dto.OrderCancellationResponse;
import com.tomatolive.order.api.dto.OrderResponse;
import com.tomatolive.order.api.dto.UpdateOrderStatusRequest;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.service.OrderCancellationService;
import com.tomatolive.order.service.OrderCreationResult;
import com.tomatolive.order.service.OrderService;
import com.tomatolive.order.service.OrderStatusService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Customer order creation (idempotent) and order history.")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
public class OrderController {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final String IDEMPOTENT_REPLAY_HEADER = "Idempotent-Replay";

    private final OrderService orderService;
    private final OrderStatusService orderStatusService;
    private final OrderCancellationService orderCancellationService;

    public OrderController(
            OrderService orderService,
            OrderStatusService orderStatusService,
            OrderCancellationService orderCancellationService
    ) {
        this.orderService = orderService;
        this.orderStatusService = orderStatusService;
        this.orderCancellationService = orderCancellationService;
    }

    @PostMapping
    @Operation(summary = "Place a new customer order using server-side menu pricing")
    public ResponseEntity<OrderResponse> createOrder(
            @AuthenticationPrincipal AuthenticatedUser customer,
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        OrderCreationResult result = orderService.createOrder(customer.userId(), idempotencyKey, request);
        if (result.replay()) {
            return ResponseEntity.ok()
                    .header(IDEMPOTENT_REPLAY_HEADER, "true")
                    .body(result.order());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result.order());
    }

    @GetMapping
    @Operation(summary = "List the authenticated customer's orders (paginated)")
    public ResponseEntity<PageResponse<OrderResponse>> listOrders(
            @AuthenticationPrincipal AuthenticatedUser customer,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(orderService.listMyOrders(customer.userId(), page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a single order belonging to the authenticated customer")
    public ResponseEntity<OrderResponse> getOrder(
            @AuthenticationPrincipal AuthenticatedUser customer,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(orderService.getMyOrder(customer.userId(), id));
    }

    @PostMapping("/{id}/status")
    @Operation(summary = "Transition order status (restaurant: PLACED->ACCEPTED->READY; rider: READY->PICKED_UP->DELIVERED)")
    public ResponseEntity<OrderResponse> updateStatus(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id,
            @Valid @RequestBody UpdateOrderStatusRequest request
    ) {
        OrderStatus target = request.status();
        boolean isRestaurant = caller.hasRole(RoleName.RESTAURANT);
        boolean isRider = caller.hasRole(RoleName.RIDER);

        if (isRestaurant && isRider) {
            if (target == OrderStatus.PICKED_UP || target == OrderStatus.DELIVERED) {
                return ResponseEntity.ok(orderStatusService.updateStatusByRider(caller.userId(), id, target));
            }
            return ResponseEntity.ok(orderStatusService.updateStatusByRestaurant(caller.userId(), id, target));
        }
        if (isRestaurant) {
            return ResponseEntity.ok(orderStatusService.updateStatusByRestaurant(caller.userId(), id, target));
        }
        if (isRider) {
            return ResponseEntity.ok(orderStatusService.updateStatusByRider(caller.userId(), id, target));
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                "Only RESTAURANT or RIDER accounts may update order status.");
    }

    @PostMapping("/{id}/cancel")
    @Operation(
            summary = "Cancel an order prior to pickup",
            description = "CUSTOMER (owner) may cancel PLACED or ACCEPTED orders. RESTAURANT (owner) and ADMIN may cancel PLACED, ACCEPTED, or READY orders. PICKED_UP and DELIVERED orders cannot be cancelled. Releases any pending rider offers/reservations and assigned rider capacity atomically. Does not fake refunds for PAID orders."
    )
    public ResponseEntity<OrderCancellationResponse> cancelOrder(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) CancelOrderRequest request
    ) {
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(orderCancellationService.cancelOrder(caller, id, reason));
    }
}
