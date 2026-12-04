package io.kuul.tool.mcp.testserver;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** A stdio MCP server on the 2026-07-28 protocol, started as a child process in tests. */
public final class ModernTestServer {

    private ModernTestServer() {}

    public static void main(String[] args) {
        // stdout carries the protocol; anything else that prints goes to stderr
        java.io.PrintStream protocolOut = System.out;
        System.setOut(System.err);
        McpJsonMapper json = McpJsonDefaults.getMapper();
        McpServer server = server(json);
        new StdioMcpTransport(server, json, System.in, protocolOut).start().block();
    }

    /** The test server with its two tools, for any modern transport. */
    public static McpServer server(McpJsonMapper json) {
        Map<String, McpSyncTool> tools =
                Map.of(
                        "list_pull_requests",
                        tool(
                                json,
                                "list_pull_requests",
                                "List today's pull requests",
                                TestServerTools.LIST_SCHEMA,
                                true,
                                a -> TestServerTools.listPullRequests("modern")),
                        "post_message",
                        tool(
                                json,
                                "post_message",
                                "Post a message to a channel",
                                TestServerTools.POST_SCHEMA,
                                false,
                                TestServerTools::postMessage));
        McpSyncToolRepository repository =
                new McpSyncToolRepository() {
                    @Override
                    public ToolsPage list(McpRequestContext ctx, String cursor) {
                        return ToolsPage.of(
                                tools.values().stream().map(McpSyncTool::definition).toList());
                    }

                    @Override
                    public McpSyncTool find(McpRequestContext ctx, String name) {
                        return tools.get(name);
                    }
                };
        return McpServer.builder()
                .serverInfo(
                        new McpSchema.Implementation(
                                "testsrv-modern", null, "1.0", null, null, null))
                .feature(ToolsFeature.ofSync(repository))
                .build();
    }

    @SuppressWarnings("unchecked")
    private static McpSyncTool tool(
            McpJsonMapper json,
            String name,
            String description,
            String schema,
            boolean readOnly,
            Function<Map<String, Object>, String> body) {
        Map<String, Object> inputSchema;
        try {
            inputSchema = json.readValue(schema, Map.class);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        McpSchema.Tool definition =
                new McpSchema.Tool(
                        name,
                        null,
                        description,
                        inputSchema,
                        null,
                        new McpSchema.ToolAnnotations(null, readOnly, !readOnly, null, null),
                        null,
                        null);
        return McpSyncTool.of(
                definition,
                (McpRequestContext ctx, McpSchema.CallToolRequest request) ->
                        McpSyncResponse.result(
                                new McpSchema.CallToolResult(
                                        List.of(
                                                new McpSchema.TextContent(
                                                        null,
                                                        body.apply(
                                                                request.arguments() == null
                                                                        ? Map.of()
                                                                        : request.arguments()),
                                                        null)),
                                        null,
                                        false,
                                        null,
                                        null)));
    }
}
