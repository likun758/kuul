package io.kuul.tool.mcp;

import io.kuul.core.model.ToolResult;
import io.kuul.governance.config.McpServersConfig;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpClientTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import io.modelcontextprotocol.modern.client.transport.StdioMcpClientTransport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** MCP 2026-07-28, through the SDK's {@code io.modelcontextprotocol.modern.client}. */
public final class ModernMcpConnector implements McpConnector {

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(ModernMcpConnector.class);

    public static final String PROTOCOL = "2026-07-28";

    private static final java.util.regex.Pattern CRLF = java.util.regex.Pattern.compile("[\\r\\n]");

    private final McpSyncClient client;
    private final McpClientTransport transport;
    private final Process process;

    private ModernMcpConnector(
            McpSyncClient client, McpClientTransport transport, Process process) {
        this.client = client;
        this.transport = transport;
        this.process = process;
    }

    /**
     * Connects and asks the server what it speaks ({@code server/discover}); a server without
     * 2026-07-28 support fails here, which is what {@code protocol: auto} falls back on.
     */
    public static ModernMcpConnector connect(McpServersConfig.Server server, Duration timeout) {
        McpClientTransport transport = null;
        Process process = null;
        try {
            if (server.transport() == McpServersConfig.Transport.STDIO) {
                process = spawn(server);
                transport =
                        StdioMcpClientTransport.builder(
                                        process.getInputStream(), process.getOutputStream())
                                .start();
            } else {
                transport = http(server);
            }
            McpSyncClient client =
                    McpClient.sync(transport)
                            .clientInfo(
                                    new McpSchema.Implementation(
                                            "kuul", null, "1.0", null, null, null))
                            .roundTimeout(timeout)
                            .build();
            client.discover();
            return new ModernMcpConnector(client, transport, process);
        } catch (RuntimeException e) {
            closeQuietly(transport);
            destroy(process);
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

    /** Starts the server with a clean environment; its stderr is drained to the log. */
    private static Process spawn(McpServersConfig.Server server) {
        List<String> command = new ArrayList<>();
        command.add(server.command());
        command.addAll(server.args());
        ProcessBuilder pb = new ProcessBuilder(command);
        McpProcesses.cleanEnvironment(pb);
        pb.environment().putAll(server.env());
        Process process;
        try {
            process = pb.start();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("could not start " + server.command(), e);
        }
        Thread.ofVirtual()
                .name("kuul-mcp-stderr-" + server.name())
                .start(() -> {
                    try (var err =
                            new java.io.BufferedReader(
                                    new java.io.InputStreamReader(
                                            process.getErrorStream(),
                                            java.nio.charset.StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = err.readLine()) != null) {
                            // the server's output must not forge log lines
                            LOG.debug(
                                    "[mcp {}] {}",
                                    CRLF.matcher(server.name()).replaceAll(" "),
                                    CRLF.matcher(line).replaceAll(" "));
                        }
                    } catch (java.io.IOException e) {
                        LOG.debug("MCP server {} stderr closed", server.name());
                    }
                });
        return process;
    }

    private static void destroy(Process process) {
        if (process != null) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
    }

    private static McpClientTransport http(McpServersConfig.Server server) {
        return HttpClientMcpTransport.builder(server.url())
                .requestCustomizer(
                        McpHttpRequestCustomizer.fromSync(
                                (request, headers, ctx) -> server.headers().forEach(headers::set)))
                .build();
    }

    @Override
    public String protocol() {
        return PROTOCOL;
    }

    @Override
    public List<RemoteTool> listTools() {
        List<RemoteTool> out = new ArrayList<>();
        try {
            for (McpSchema.Tool t : client.listTools().list().tools()) {
                out.add(
                        new RemoteTool(
                                t.name(),
                                t.description(),
                                McpResults.toTree(t.inputSchema()),
                                t.annotations() != null
                                        && Boolean.TRUE.equals(t.annotations().readOnlyHint())));
            }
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
                    client.tool(tool)
                            .arguments(McpResults.toMap(arguments))
                            .callTimeout(timeout)
                            .call();
        } catch (McpException e) {
            return ToolResult.error("MCP error: " + e.getMessage(), false);
        } catch (RuntimeException e) {
            throw new McpConnectionException("call failed: " + McpResults.describe(e), e, true);
        }
        StringBuilder text = new StringBuilder();
        for (McpSchema.Content c : result.content()) {
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append(c instanceof McpSchema.TextContent t ? t.text() : "[non-text content]");
        }
        return Boolean.TRUE.equals(result.isError())
                ? ToolResult.error(text.toString(), false)
                : ToolResult.ok(text.toString());
    }

    @Override
    public void close() {
        closeQuietly(transport);
        destroy(process);
    }

    private static void closeQuietly(McpClientTransport transport) {
        if (transport instanceof AutoCloseable c) {
            try {
                c.close();
            } catch (Exception e) {
                LOG.debug("closing an MCP transport failed", e);
            }
        }
    }
}
