package com.tomatolive.catalog.api;

import com.tomatolive.catalog.api.dto.AdminApproveRestaurantApplicationResponse;
import com.tomatolive.catalog.api.dto.AdminRestaurantApplicationResponse;
import com.tomatolive.catalog.api.dto.PageResponse;
import com.tomatolive.catalog.api.dto.RejectRestaurantApplicationRequest;
import com.tomatolive.catalog.domain.ApplicationStatus;
import com.tomatolive.catalog.service.RestaurantApplicationService;
import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.identity.security.AuthenticatedUser;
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
@RequestMapping("/api/admin/applications/restaurants")
@Tag(name = "Admin - Restaurant Applications")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
public class AdminRestaurantApplicationController {

    private final RestaurantApplicationService applicationService;

    public AdminRestaurantApplicationController(RestaurantApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @GetMapping
    public ResponseEntity<PageResponse<AdminRestaurantApplicationResponse>> list(
            @RequestParam(required = false) ApplicationStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(applicationService.listForAdminWithApplicant(status, page, size));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<AdminApproveRestaurantApplicationResponse> approve(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser admin
    ) {
        return ResponseEntity.ok(applicationService.approveApplicationForAdmin(id, admin.userId()));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<AdminRestaurantApplicationResponse> reject(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser admin,
            @Valid @RequestBody RejectRestaurantApplicationRequest request
    ) {
        return ResponseEntity.ok(applicationService.rejectApplicationForAdmin(id, admin.userId(), request));
    }
}
