package io.kuul.core.audit;

import java.time.Instant;
import java.util.Objects;

/**
 * Record of one tool call (tool_invocations), written for every call whatever the outcome.
 *
 * @param invocationId id
 * @param sessionId session, may be {@code null}
 * @param traceId trace id
 * @param profileName profile
 * @param toolName tool
 * @param paramsJson redacted, truncated arguments
 * @param status outcome
 * @param result output, truncated
 * @param error error, truncated
 * @param attempts attempts including retries
 * @param durationMs total time
 * @param createdAt time
 */
public record ToolInvocation(
        String invocationId,
        String sessionId,
        String traceId,
        String profileName,
        String toolName,
        String paramsJson,
        Status status,
        String result,
        String error,
        int attempts,
        long durationMs,
        Instant createdAt) {

    /** Stored outcome of a tool call. */
    public enum Status {
        COMPLETED,
        FAILED,
        TIMEOUT,
        DENIED,
        NOT_FOUND,
        INVALID
    }

    public ToolInvocation {
        Objects.requireNonNull(invocationId, "invocationId");
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(toolName, "toolName");
        Objects.requireNonNull(status, "status");
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }
}
