package io.kuul.core.model;

import java.util.Objects;
import tools.jackson.databind.JsonNode;

/**
 * A tool call requested by the model. Never executed here: it is handed to {@code ToolExecutor}.
 *
 * @param id id given by the model; the TOOL result message refers back to it
 * @param name tool name as registered (MCP tools use {@code <server>.<tool>})
 * @param arguments parsed JSON arguments; {@code null} when {@code malformed}
 * @param rawArguments the arguments exactly as the model sent them
 * @param malformed true when the arguments were not valid JSON
 */
public record ToolCall(
        String id, String name, JsonNode arguments, String rawArguments, boolean malformed) {

    public ToolCall {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        if (!malformed) {
            Objects.requireNonNull(arguments, "arguments");
        }
    }

    public static ToolCall of(String id, String name, JsonNode arguments) {
        return new ToolCall(id, name, arguments, arguments.toString(), false);
    }

    public static ToolCall malformed(String id, String name, String rawArguments) {
        return new ToolCall(id, name, null, rawArguments, true);
    }
}
