package com.tomatolive.identity.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Locale;

public record ResendVerificationRequest(
        @NotBlank(message = "email is required")
        @Email(message = "email must be a valid email address")
        @Size(max = 255, message = "email must be at most 255 characters")
        String email
) {
    public ResendVerificationRequest {
        email = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
