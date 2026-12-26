package com.tomatolive.rider.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RejectRiderApplicationRequest(
        @NotBlank(message = "rejectionReason is required")
        @Size(max = 500, message = "rejectionReason must be at most 500 characters")
        String rejectionReason
) {
}
