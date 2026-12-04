package io.kuul.tool.mcp;

import io.kuul.core.model.ToolResult;
import io.kuul.governance.config.McpServersConfig;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** MCP 2025-11-25 and earlier, through the SDK's {@code io.modelcontextprotocol.client}. */
public final class LegacyMcpConnector implements McpConnector {

    public static final String PROTOCOL = "2025-11-25";

    private final McpSyncClient client;

    private LegacyMcpConnector(McpSyncClient client) {
        this.client = client;
    }

    /** Connects and initializes; throws {@link McpConnectionException} on failure. */
    public static LegacyMcpConnector connect(McpServersConfig.Server server, Duration timeout) {
        McpSyncClient client = null;
        try {
            client =
                    McpClient.sync(transport(server))
                            .requestTimeout(timeout)
                            .initializationTimeout(timeout)
                            .clientInfo(new McpSchema.Implementation("kuul", "1.0"))
                            .build();
            client.initialize();
            return new LegacyMcpConnector(client);
        } catch (RuntimeException e) {
            if (client != null) {
                client.close();
            }
            throw new McpConnectionException(
                    "MCP server "
                            + server.name()
                            + " ("
                            + PROTOCOL
                            + "): "
                            + McpResults.describe(e),
                    e);
        }
    }

    private static McpClientTransport transport(McpServersConfig.Server server) {
        if (server.transport() == McpServersConfig.Transport.STDIO) {
            ServerParameters params =
                    ServerParameters.builder(server.command())
                            .args(server.args())
                            .env(server.env())
                            .build();
            return new CleanEnvStdioClientTransport(params);
        }
        URI url = URI.create(server.url());
        String base = url.getScheme() + "://" + url.getRawAuthority();
        String path =
                url.getRawPath() == null || url.getRawPath().isEmpty() ? "/" : url.getRawPath();
        return HttpClientStreamableHttpTransport.builder(base)
                .endpoint(path)
                .httpRequestCustomizer((builder, method, endpoint, body, ctx) ->
                        server.headers().forEach(builder::header))
                .build();
    }

    /** The SDK transport with a clean environment; the SDK then adds {@code env} on top. */
    private static final class CleanEnvStdioClientTransport extends StdioClientTransport {
        CleanEnvStdioClientTransport(ServerParameters params) {
            super(params, McpJsonDefaults.getMapper());
        }

        @Override
        protected ProcessBuilder getProcessBuilder() {
            ProcessBuilder pb = new ProcessBuilder();
            McpProcesses.cleanEnvironment(pb);
            return pb;
        }
    }

    @Override
    public String protocol() {
        return PROTOCOL;
    }

    @Override
    public List<RemoteTool> listTools() {
        List<RemoteTool> out = new ArrayList<>();
        try {
            String cursor = null;
            do {
                McpSchema.ListToolsResult page = client.listTools(cursor);
                for (McpSchema.Tool t : page.tools()) {
                    out.add(
                            new RemoteTool(
                                    t.name(),
                                    t.description(),
                                    McpResults.toTree(t.inputSchema()),
                                    t.annotations() != null
                                            && Boolean.TRUE.equals(
                                                    t.annotations().readOnlyHint())));
                }
                cursor = page.nextCursor();
            } while (cursor != null && !cursor.isEmpty());
        } catch (RuntimeException e) {
            throw new McpConnectionException("listing tools failed: " + McpResults.describe(e), e);
        }
        return out;
    }

    @Override
    public ToolResult call(String tool, JsonNode arguments, Duration timeout) {
        McpSchema.CallToolResult result;
        try {
            result =
                    client.callTool(
                            new McpSchema.CallToolRequest(tool, McpResults.toMap(arguments)));
        } catch (io.modelcontextprotocol.spec.McpError e) {
            return ToolResult.error("MCP error: " + e.getMessage(), false);
        } catch (RuntimeException e) {
            throw new McpConnectionException("call failed: " + McpResults.describe(e), e, true);
        }
        StringBuilder text = new StringBuilder();
        for (McpSchema.Content c : result.content()) {
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append(c instanceof McpSchema.TextContent t ? t.text() : "[" + c.type() + "]");
        }
        return Boolean.TRUE.equals(result.isError())
                ? ToolResult.error(text.toString(), false)
                : ToolResult.ok(text.toString());
    }

    @Override
    public void close() {
        client.closeGracefully();
    }
}
