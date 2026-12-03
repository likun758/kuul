package io.kuul.core.model;

import java.util.List;
import java.util.Objects;

/**
 * Result of one agent turn.
 *
 * @param content final answer (or the best available text when stopped early)
 * @param iterations ReAct iterations used
 * @param toolCalls name and status of each tool call made
 * @param traceId trace id shared by logs, audit and call records
 * @param stopReason why the loop stopped
 */
public record AgentResponse(
        String content,
        int iterations,
        List<ToolCallSummary> toolCalls,
        String traceId,
        StopReason stopReason) {

    /** Why the ReAct loop stopped. */
    public enum StopReason {
        FINAL_ANSWER,
        MAX_ITERATIONS,
        DEADLINE_EXCEEDED,
        PROVIDER_ERROR
    }

    /** Name and outcome of one tool call. */
    public record ToolCallSummary(String name, ToolResult.Status status) {}

    public AgentResponse {
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(stopReason, "stopReason");
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }
}
