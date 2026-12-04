package io.kuul.tool.mcp;

import io.kuul.core.model.ToolResult;
import java.time.Duration;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** One live connection to an MCP server, in one protocol version. */
public interface McpConnector extends AutoCloseable {

    /** {@code 2026-07-28} or {@code 2025-11-25}. */
    String protocol();

    /** Every tool the server offers (all pages). */
    List<RemoteTool> listTools();

    /**
     * Calls a tool. A tool-level error comes back as a {@link ToolResult}; a broken connection
     * throws {@link McpConnectionException}.
     */
    ToolResult call(String tool, JsonNode arguments, Duration timeout);

    @Override
    void close();
}
