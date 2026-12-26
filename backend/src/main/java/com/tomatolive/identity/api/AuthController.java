package com.tomatolive.identity.api;

import com.tomatolive.common.config.OpenApiConfig;
import com.tomatolive.identity.api.dto.AuthResponse;
import com.tomatolive.identity.api.dto.ConfirmEmailVerificationRequest;
import com.tomatolive.identity.api.dto.EmailVerificationResponse;
import com.tomatolive.identity.api.dto.GenericMessageResponse;
import com.tomatolive.identity.api.dto.LoginRequest;
import com.tomatolive.identity.api.dto.RegisterCustomerRequest;
import com.tomatolive.identity.api.dto.ResendVerificationRequest;
import com.tomatolive.identity.api.dto.UserProfileResponse;
import com.tomatolive.identity.security.AuthenticatedUser;
import com.tomatolive.identity.service.AuthService;
import com.tomatolive.identity.service.EmailVerificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Customer registration, login, and current user profile.")
public class AuthController {

    private final AuthService authService;
    private EmailVerificationService emailVerificationService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @Autowired(required = false)
    public void setEmailVerificationService(EmailVerificationService emailVerificationService) {
        this.emailVerificationService = emailVerificationService;
    }

    @PostMapping("/register")
    @Operation(summary = "Register a new customer account (starts PENDING_VERIFICATION)")
    public ResponseEntity<AuthResponse> registerCustomer(@Valid @RequestBody RegisterCustomerRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.registerCustomer(request));
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate with email and password and receive a JWT access token")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @GetMapping("/me")
    @Operation(
            summary = "Get the authenticated user's profile, status, email verification, and active roles",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME_NAME)
    )
    public ResponseEntity<UserProfileResponse> me(@AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(authService.getCurrentUser(principal));
    }

    @PostMapping("/verify-email/resend")
    @Operation(summary = "Request a new email verification link (always returns 202 to avoid enumeration)")
    public ResponseEntity<GenericMessageResponse> resendVerification(
            @Valid @RequestBody ResendVerificationRequest request,
            HttpServletRequest servletRequest
    ) {
        return ResponseEntity.accepted()
                .body(emailVerificationService.resendVerification(request.email(), extractClientIp(servletRequest)));
    }

    @PostMapping("/verify-email/confirm")
    @Operation(summary = "Confirm email ownership using a single-use 6-digit email OTP")
    public ResponseEntity<EmailVerificationResponse> confirmVerification(
            @Valid @RequestBody ConfirmEmailVerificationRequest request
    ) {
        return ResponseEntity.ok(emailVerificationService.confirmOtp(request.email(), request.otp()));
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
