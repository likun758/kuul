package io.kuul.tool.mcp.testserver;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.servlet.http.HttpServlet;
import java.nio.file.Path;
import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;

/** One of the test MCP servers, served over HTTP from an embedded Tomcat on a free port. */
public final class HttpTestServer implements AutoCloseable {

    private final Tomcat tomcat;
    private final McpSyncServer legacyServer;

    private HttpTestServer(Tomcat tomcat, McpSyncServer legacyServer) {
        this.tomcat = tomcat;
        this.legacyServer = legacyServer;
    }

    /** Legacy (2025-11-25) Streamable HTTP at {@code /mcp}. */
    public static HttpTestServer legacy(Path baseDir) throws LifecycleException {
        McpJsonMapper json = McpJsonDefaults.getMapper();
        HttpServletStreamableServerTransportProvider transport =
                HttpServletStreamableServerTransportProvider.builder()
                        .jsonMapper(json)
                        .mcpEndpoint("/mcp")
                        .build();
        McpSyncServer server =
                McpServer.sync(transport)
                        .serverInfo("testsrv-legacy-http", "1.0")
                        .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                        .tools(LegacyTestServer.tools(json))
                        .build();
        return new HttpTestServer(serve(baseDir, transport), server);
    }

    /** Modern (2026-07-28) HTTP at {@code /mcp}. */
    public static HttpTestServer modern(Path baseDir) throws LifecycleException {
        McpJsonMapper json = McpJsonDefaults.getMapper();
        HttpServletMcpTransport transport =
                HttpServletMcpTransport.builder(ModernTestServer.server(json))
                        .endpoint("/mcp")
                        .build();
        return new HttpTestServer(serve(baseDir, transport), null);
    }

    private static Tomcat serve(Path baseDir, HttpServlet servlet) throws LifecycleException {
        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(baseDir.toString());
        tomcat.setHostname("localhost");
        tomcat.setPort(0);
        tomcat.getConnector();
        Context ctx = tomcat.addContext("", null);
        Tomcat.addServlet(ctx, "mcp", servlet).setAsyncSupported(true);
        ctx.addServletMappingDecoded("/mcp", "mcp");
        tomcat.start();
        return tomcat;
    }

    public String url() {
        return "http://localhost:" + tomcat.getConnector().getLocalPort() + "/mcp";
    }

    @Override
    public void close() throws LifecycleException {
        if (legacyServer != null) {
            legacyServer.close();
        }
        tomcat.stop();
        tomcat.destroy();
    }
}
