package com.tomatolive.identity.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Locale;

/**
 * Public customer registration payload.
 * Intentionally excludes any role field so callers can never self-register as ADMIN, RESTAURANT, or RIDER.
 */
public record RegisterCustomerRequest(
        @NotBlank(message = "fullName is required")
        @Size(max = 150, message = "fullName must be at most 150 characters")
        String fullName,

        @NotBlank(message = "email is required")
        @Email(message = "email must be a valid email address")
        @Size(max = 255, message = "email must be at most 255 characters")
        String email,

        @NotBlank(message = "password is required")
        @Size(min = 8, max = 128, message = "password must be between 8 and 128 characters")
        String password,

        @Size(max = 30, message = "phone must be at most 30 characters")
        String phone
) {
    public RegisterCustomerRequest {
        email = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
