package com.tomatolive.rider.api;

import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.dispatch.service.DispatchTransactionalService;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.service.OrderStatusService;
import com.tomatolive.rider.api.dto.OfferActionResponse;
import com.tomatolive.rider.api.dto.RiderLocationResponse;
import com.tomatolive.rider.api.dto.RiderOffersResponse;
import com.tomatolive.rider.api.dto.RiderOrderResponse;
import com.tomatolive.rider.api.dto.RiderProfileResponse;
import com.tomatolive.rider.api.dto.UpdateRiderLocationRequest;
import com.tomatolive.rider.service.RiderLocationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Riders", description = "Rider profile, availability, GPS location, offers, and assigned deliveries.")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
public class RiderController {

    private final RiderLocationService riderLocationService;
    private final DispatchTransactionalService dispatchTransactionalService;
    private final OrderStatusService orderStatusService;

    public RiderController(
            RiderLocationService riderLocationService,
            DispatchTransactionalService dispatchTransactionalService,
            OrderStatusService orderStatusService
    ) {
        this.riderLocationService = riderLocationService;
        this.dispatchTransactionalService = dispatchTransactionalService;
        this.orderStatusService = orderStatusService;
    }

    @GetMapping("/{id}/profile")
    @Operation(summary = "Get rider profile, online status, capacity, and last location")
    public ResponseEntity<RiderProfileResponse> getProfile(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(riderLocationService.getProfile(caller, id));
    }

    @PostMapping("/{id}/offline")
    @Operation(summary = "Mark rider offline immediately and remove from live Redis GEO index")
    public ResponseEntity<RiderProfileResponse> goOffline(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(riderLocationService.goOffline(caller, id));
    }

    @PostMapping("/{id}/location")
    @Operation(summary = "Update rider live GPS location (monotonic, synced to Redis GEO)")
    public ResponseEntity<RiderLocationResponse> updateLocation(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id,
            @Valid @RequestBody UpdateRiderLocationRequest request
    ) {
        return ResponseEntity.ok(riderLocationService.updateLocation(caller, id, request));
    }

    @GetMapping("/{id}/offers")
    @Operation(summary = "List active PENDING delivery offers for a rider")
    public ResponseEntity<RiderOffersResponse> getOffers(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(dispatchTransactionalService.getActiveOffersForRider(caller, id));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    @Operation(summary = "Accept a pending delivery offer atomically")
    public ResponseEntity<OfferActionResponse> acceptOffer(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id,
            @PathVariable UUID offerId
    ) {
        return ResponseEntity.ok(dispatchTransactionalService.acceptOffer(caller, id, offerId));
    }

    @PostMapping("/{id}/offers/{offerId}/reject")
    @Operation(summary = "Reject a pending delivery offer and release reserved capacity")
    public ResponseEntity<OfferActionResponse> rejectOffer(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id,
            @PathVariable UUID offerId
    ) {
        return ResponseEntity.ok(dispatchTransactionalService.rejectOffer(caller, id, offerId));
    }

    @GetMapping("/{id}/orders")
    @Operation(summary = "List active and completed orders assigned to this rider (paginated)")
    public ResponseEntity<PageResponse<RiderOrderResponse>> listOrders(
            @AuthenticationPrincipal AuthenticatedUser caller,
            @PathVariable UUID id,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(orderStatusService.listRiderOrders(caller, id, status, page, size));
    }
}
