package com.tomatolive.rider.api;

import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.rider.api.dto.RiderApplicationResponse;
import com.tomatolive.rider.api.dto.SubmitRiderApplicationRequest;
import com.tomatolive.rider.service.RiderApplicationService;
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
@RequestMapping("/api/applications/rider")
@Tag(name = "Rider Applications", description = "Submit and track delivery partner onboarding applications.")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
public class RiderApplicationController {

    private final RiderApplicationService applicationService;

    public RiderApplicationController(RiderApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping
    @Operation(summary = "Submit a rider application (requires ACTIVE, email-verified account)")
    public ResponseEntity<RiderApplicationResponse> submit(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody SubmitRiderApplicationRequest request
    ) {
        RiderApplicationResponse created = applicationService.submitApplication(principal.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/me")
    @Operation(summary = "List the authenticated user's rider applications")
    public ResponseEntity<List<RiderApplicationResponse>> myApplications(
            @AuthenticationPrincipal AuthenticatedUser principal
    ) {
        return ResponseEntity.ok(applicationService.listMyApplications(principal.userId()));
    }
}
