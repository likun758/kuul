package io.kuul.core.model;

import java.util.Objects;

/**
 * Outcome of one tool call, always produced by {@code ToolExecutor} (exceptions become results).
 *
 * @param status outcome
 * @param content output on success, already truncated to the configured limit
 * @param error reason on failure; sent back to the model
 * @param retryable only meaningful for {@link Status#ERROR}
 */
public record ToolResult(Status status, String content, String error, boolean retryable) {

    /** Outcome of a tool call. */
    public enum Status {
        OK,
        ERROR,
        DENIED,
        NOT_FOUND,
        INVALID,
        TIMEOUT
    }

    public ToolResult {
        Objects.requireNonNull(status, "status");
        content = content == null ? "" : content;
    }

    public static ToolResult ok(String content) {
        return new ToolResult(Status.OK, content, null, false);
    }

    public static ToolResult error(String error, boolean retryable) {
        return new ToolResult(Status.ERROR, "", error, retryable);
    }

    public static ToolResult failure(Status status, String error) {
        return new ToolResult(status, "", error, false);
    }
}
