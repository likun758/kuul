package io.kuul.core.model;

import java.util.Objects;
import tools.jackson.databind.JsonNode;

/**
 * Metadata of a tool: what the model sees, plus risk and origin for governance.
 *
 * @param name registered name
 * @param description shown to the model
 * @param inputSchema JSON Schema of the arguments
 * @param risk HIGH tools can never be granted through a wildcard
 * @param source where the tool comes from
 */
public record ToolSpec(
        String name, String description, JsonNode inputSchema, Risk risk, Source source) {

    /** Risk level. */
    public enum Risk {
        LOW,
        HIGH
    }

    /** Origin of a tool. */
    public enum Source {
        BUILTIN,
        MCP,
        PLUGIN
    }

    public ToolSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(inputSchema, "inputSchema");
        Objects.requireNonNull(risk, "risk");
        Objects.requireNonNull(source, "source");
        description = description == null ? "" : description;
    }
}
