package io.kuul.provider;

import io.kuul.core.model.ToolSpec;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

/**
 * The only kind of tool callback kuul hands to Spring AI (constitution IV / C4): it carries the
 * tool's definition so the model can see it, and refuses to run. Execution belongs to {@code
 * ToolExecutor} alone.
 */
public final class DefinitionOnlyToolCallback implements ToolCallback {

    private final ToolDefinition definition;

    public DefinitionOnlyToolCallback(ToolSpec spec) {
        this.definition =
                ToolDefinition.builder()
                        .name(ToolNames.encode(spec.name()))
                        .description(spec.description())
                        .inputSchema(spec.inputSchema().toString())
                        .build();
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return definition;
    }

    @Override
    public final String call(String toolInput) {
        throw new IllegalStateException(
                "kuul: tool execution belongs to ToolExecutor, Spring AI must not run '"
                        + definition.name()
                        + "'");
    }
}
