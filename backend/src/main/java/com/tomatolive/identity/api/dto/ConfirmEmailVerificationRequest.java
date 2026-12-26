package com.tomatolive.identity.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Locale;

public record ConfirmEmailVerificationRequest(
        @NotBlank(message = "email is required")
        @Email(message = "email must be a valid email address")
        @Size(max = 255, message = "email must be at most 255 characters")
        String email,

        @NotBlank(message = "otp is required")
        @Pattern(regexp = "^\\d{6}$", message = "otp must be a 6-digit numeric code")
        String otp
) {
    public ConfirmEmailVerificationRequest {
        email = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
        otp = otp == null ? null : otp.trim();
    }
}
