package io.kuul.tool.mcp;

import java.util.List;
import java.util.Map;

/**
 * Environment for MCP server processes: only {@code PATH}, {@code HOME} and {@code LANG} are
 * inherited from kuul, plus the server's own {@code env} from mcp_servers.yaml. Provider keys and
 * other servers' secrets never reach a server.
 */
final class McpProcesses {

    static final List<String> INHERITED = List.of("PATH", "HOME", "LANG");

    private McpProcesses() {}

    static void cleanEnvironment(ProcessBuilder pb) {
        Map<String, String> env = pb.environment();
        Map<String, String> kept = new java.util.HashMap<>();
        for (String k : INHERITED) {
            if (env.containsKey(k)) {
                kept.put(k, env.get(k));
            }
        }
        env.clear();
        env.putAll(kept);
    }
}
