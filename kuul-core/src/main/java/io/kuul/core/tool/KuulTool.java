package io.kuul.core.tool;

import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import tools.jackson.databind.JsonNode;

/** A tool. Only {@code ToolExecutor} may call {@link #execute}. */
public interface KuulTool {

    ToolSpec spec();

    ToolResult execute(JsonNode input, ToolContext ctx);
}
