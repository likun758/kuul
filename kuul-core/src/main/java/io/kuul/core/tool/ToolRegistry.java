package io.kuul.core.tool;

import io.kuul.core.model.ToolSpec;
import java.util.List;
import java.util.Optional;

/** All known tools (built-in, MCP, plugin). */
public interface ToolRegistry {

    Optional<KuulTool> find(String name);

    List<ToolSpec> all();
}
