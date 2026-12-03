package io.kuul.core.provider;

import io.kuul.core.model.ToolCall;
import java.util.List;

/**
 * One model response.
 *
 * @param content text, may be {@code null} when the model only calls tools
 * @param toolCalls requested tool calls, to be run by ToolExecutor
 * @param usage token usage; fields are {@code null} when the provider did not report them
 * @param model model that answered
 * @param latencyMs round-trip time
 */
public record ProviderResponse(
        String content, List<ToolCall> toolCalls, Usage usage, String model, long latencyMs) {

    /** Token usage; either value may be {@code null}. */
    public record Usage(Integer promptTokens, Integer completionTokens) {
        public static final Usage UNKNOWN = new Usage(null, null);
    }

    public ProviderResponse {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        usage = usage == null ? Usage.UNKNOWN : usage;
    }
}
