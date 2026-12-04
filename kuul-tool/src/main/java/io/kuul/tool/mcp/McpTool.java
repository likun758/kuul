package io.kuul.tool.mcp;

import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.ToolContext;
import tools.jackson.databind.JsonNode;

/**
 * One MCP tool, registered as {@code <server>.<tool>}. Runs only through {@code ToolExecutor} like
 * every other tool, so policy, schema validation and audit apply to it.
 */
public final class McpTool implements KuulTool {

    private final String server;
    private final String remoteName;
    private final ToolSpec spec;
    private final McpClientService service;

    McpTool(String server, RemoteTool remote, ToolSpec.Risk risk, McpClientService service) {
        this.server = server;
        this.remoteName = remote.name();
        this.spec =
                new ToolSpec(
                        server + "." + remote.name(),
                        remote.description(),
                        remote.inputSchema(),
                        risk,
                        ToolSpec.Source.MCP);
        this.service = service;
    }

    @Override
    public ToolSpec spec() {
        return spec;
    }

    @Override
    public ToolResult execute(JsonNode input, ToolContext ctx) {
        return service.call(server, remoteName, input);
    }
}
