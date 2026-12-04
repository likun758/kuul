package io.kuul.web;

import java.time.Instant;

/**
 * The one error body of the REST API (rest-api.md).
 *
 * @param code stable error code, e.g. {@code SESSION_BUSY}
 * @param message human-readable detail (never a stack trace)
 * @param traceId the request's trace id
 * @param timestamp ISO-8601 UTC
 */
public record ErrorResponse(String code, String message, String traceId, String timestamp) {

    public static ErrorResponse of(String code, String message, String traceId) {
        return new ErrorResponse(code, message, traceId, Instant.now().toString());
    }
}
