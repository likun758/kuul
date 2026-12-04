package io.kuul.tool.mcp;

import io.kuul.governance.config.McpServersConfig;
import io.kuul.tool.mcp.testserver.LegacyTestServer;
import io.kuul.tool.mcp.testserver.ModernTestServer;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Server configs that start the test MCP servers as child JVMs on the test classpath. */
public final class TestServers {

    private TestServers() {}

    public static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    public static List<String> args(Class<?> main) {
        return List.of("-cp", System.getProperty("java.class.path"), main.getName());
    }

    public static McpServersConfig.Server legacy(
            String name, McpServersConfig.Protocol protocol, Path out) {
        return server(name, protocol, LegacyTestServer.class, out);
    }

    public static McpServersConfig.Server modern(
            String name, McpServersConfig.Protocol protocol, Path out) {
        return server(name, protocol, ModernTestServer.class, out);
    }

    private static McpServersConfig.Server server(
            String name, McpServersConfig.Protocol protocol, Class<?> main, Path out) {
        return new McpServersConfig.Server(
                name,
                McpServersConfig.Transport.STDIO,
                protocol,
                java(),
                args(main),
                out == null ? Map.of() : Map.of("TESTSRV_OUT", out.toString()),
                null,
                null,
                Map.of());
    }
}
