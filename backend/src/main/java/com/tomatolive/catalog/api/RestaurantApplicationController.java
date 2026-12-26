package com.tomatolive.catalog.api;

import com.tomatolive.catalog.api.dto.RestaurantApplicationResponse;
import com.tomatolive.catalog.api.dto.SubmitRestaurantApplicationRequest;
import com.tomatolive.catalog.service.RestaurantApplicationService;
import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.identity.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/applications/restaurant")
@Tag(name = "Restaurant Applications", description = "Submit and track restaurant onboarding applications.")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
public class RestaurantApplicationController {

    private final RestaurantApplicationService applicationService;

    public RestaurantApplicationController(RestaurantApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping
    @Operation(summary = "Submit a restaurant application (requires ACTIVE, email-verified account)")
    public ResponseEntity<RestaurantApplicationResponse> submit(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody SubmitRestaurantApplicationRequest request
    ) {
        RestaurantApplicationResponse created = applicationService.submitApplication(principal.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/me")
    @Operation(summary = "List the authenticated user's restaurant applications")
    public ResponseEntity<List<RestaurantApplicationResponse>> myApplications(
            @AuthenticationPrincipal AuthenticatedUser principal
    ) {
        return ResponseEntity.ok(applicationService.listMyApplications(principal.userId()));
    }
}
