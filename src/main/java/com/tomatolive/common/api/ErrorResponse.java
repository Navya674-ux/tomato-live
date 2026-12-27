package com.tomatolive.common.api;

import java.time.Instant;

/**
 * Standardized error payload returned across all REST error responses.
 */
public record ErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        String path
) {
}
