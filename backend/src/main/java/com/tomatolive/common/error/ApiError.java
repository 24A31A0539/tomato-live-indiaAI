package com.tomatolive.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;

/**
 * Standard JSON error envelope returned by all Tomato Live API endpoints on failure.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(
        Instant timestamp,
        int status,
        String error,
        String code,
        String message,
        String path,
        Map<String, String> details
) {
    public static ApiError of(int status, String error, String code, String message, String path) {
        return new ApiError(Instant.now(), status, error, code, message, path, null);
    }

    public static ApiError of(
            int status,
            String error,
            String code,
            String message,
            String path,
            Map<String, String> details
    ) {
        return new ApiError(Instant.now(), status, error, code, message, path, details);
    }
}
