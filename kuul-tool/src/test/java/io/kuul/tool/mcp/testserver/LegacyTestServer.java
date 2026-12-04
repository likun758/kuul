package io.kuul.tool.mcp.testserver;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/** A stdio MCP server on the 2025-11-25 (legacy) protocol, started as a child process in tests. */
public final class LegacyTestServer {

    private LegacyTestServer() {}

    public static void main(String[] args) throws InterruptedException {
        // stdout carries the protocol; anything else that prints goes to stderr
        java.io.PrintStream protocolOut = System.out;
        System.setOut(System.err);
        McpJsonMapper json = McpJsonDefaults.getMapper();
        McpSyncServer server =
                McpServer.sync(new StdioServerTransportProvider(json, System.in, protocolOut))
                        .serverInfo("testsrv-legacy", "1.0")
                        .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                        .tools(tools(json))
                        .build();
        new CountDownLatch(1).await(); // served until the client closes the process
        server.close();
    }

    /** The two test tools, for any legacy transport. */
    public static List<McpServerFeatures.SyncToolSpecification> tools(McpJsonMapper json) {
        return List.of(
                tool(
                        json,
                        "list_pull_requests",
                        "List today's pull requests",
                        TestServerTools.LIST_SCHEMA,
                        true,
                        a -> TestServerTools.listPullRequests("legacy")),
                tool(
                        json,
                        "post_message",
                        "Post a message to a channel",
                        TestServerTools.POST_SCHEMA,
                        false,
                        TestServerTools::postMessage));
    }

    private static McpServerFeatures.SyncToolSpecification tool(
            McpJsonMapper json,
            String name,
            String description,
            String schema,
            boolean readOnly,
            java.util.function.Function<java.util.Map<String, Object>, String> body) {
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(
                        McpSchema.Tool.builder(name, json, schema)
                                .description(description)
                                .annotations(
                                        new McpSchema.ToolAnnotations(
                                                null, readOnly, !readOnly, null, null, null))
                                .build())
                .callHandler((exchange, request) ->
                        new McpSchema.CallToolResult(
                                List.of(
                                        new McpSchema.TextContent(
                                                null,
                                                body.apply(
                                                        request.arguments() == null
                                                                ? java.util.Map.of()
                                                                : request.arguments()),
                                                null)),
                                false,
                                null,
                                null))
                .build();
    }
}
