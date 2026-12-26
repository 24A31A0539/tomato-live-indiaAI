package com.tomatolive.support.api;

import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.support.api.dto.SupportAskRequest;
import com.tomatolive.support.api.dto.SupportAskResponse;
import com.tomatolive.support.service.SupportChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@Tag(name = "AI Support", description = "Tool-grounded, read-only AI customer support assistant.")
public class SupportController {

    private final SupportChatService supportChatService;

    public SupportController(SupportChatService supportChatService) {
        this.supportChatService = supportChatService;
    }

    @PostMapping("/ask")
    @Operation(
            summary = "Ask the AI support assistant about an order",
            description = "CUSTOMER-only endpoint requiring ACTIVE status and verified email. "
                    + "All answers are grounded in read-only PostgreSQL (REPEATABLE_READ) and separately timestamped Redis data. "
                    + "`evidence_as_of` reflects the PostgreSQL snapshot read timestamp; Redis rider location is fetched separately. "
                    + "`provider` reports the source actually used (`OPENAI`, `MOCK`, `FALLBACK_LOCAL`, or `LOCAL` when no provider was invoked). "
                    + "Internal operational delay diagnostics are never returned to customers.",
            security = @SecurityRequirement(name = "bearerAuth"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Grounded answer or order-selection prompt"),
                    @ApiResponse(responseCode = "400", description = "Invalid question or order_id"),
                    @ApiResponse(responseCode = "401", description = "Authentication required"),
                    @ApiResponse(responseCode = "403", description = "Role, verification, or order ownership denied"),
                    @ApiResponse(responseCode = "404", description = "Order not found"),
                    @ApiResponse(responseCode = "429", description = "Rate limit exceeded"),
                    @ApiResponse(responseCode = "503", description = "Order data temporarily unavailable")
            }
    )
    public SupportAskResponse ask(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody SupportAskRequest request
    ) {
        return supportChatService.ask(principal, request);
    }
}
