package io.kuul.governance.config;

import com.networknt.schema.Schema;
import io.kuul.core.model.ToolSpec;
import io.kuul.governance.schema.JsonSchemas;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Parsed {@code .kuul/mcp_servers.yaml}: one entry per MCP server, whose tools register as {@code
 * <server>.<tool>}. Secrets in {@code env} / {@code headers} go through {@link SecretResolver}.
 *
 * @param servers name → server, in file order
 */
public record McpServersConfig(Map<String, Server> servers) {

    private static final String FILE = "mcp_servers.yaml";
    private static final YAMLMapper YAML = YAMLMapper.builder().build();
    private static final Schema SCHEMA = JsonSchemas.load("schema/mcp-servers.schema.json");

    /** How kuul reaches the server. */
    public enum Transport {
        STDIO,
        HTTP
    }

    /** Which MCP protocol to speak. */
    public enum Protocol {
        /** Try 2026-07-28 first, fall back to 2025-11-25. */
        AUTO,
        /** 2026-07-28 only. */
        MODERN,
        /** 2025-11-25 and earlier only. */
        LEGACY
    }

    /**
     * One MCP server. {@link #toString()} never shows env or header values.
     *
     * @param name server name (tool namespace)
     * @param transport stdio or http
     * @param protocol protocol choice
     * @param command stdio: the program to start
     * @param args stdio: its arguments
     * @param env stdio: extra environment, secrets resolved
     * @param url http: endpoint
     * @param headers http: extra headers, secrets resolved
     * @param risks tool name → risk; see {@link #configuredRisk}
     */
    public record Server(
            String name,
            Transport transport,
            Protocol protocol,
            String command,
            List<String> args,
            Map<String, String> env,
            String url,
            Map<String, String> headers,
            Map<String, ToolSpec.Risk> risks) {

        public Server {
            args = args == null ? List.of() : List.copyOf(args);
            env = env == null ? Map.of() : Map.copyOf(env);
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            risks = risks == null ? Map.of() : Map.copyOf(risks);
            protocol = protocol == null ? Protocol.AUTO : protocol;
        }

        /**
         * The risk set for a tool in mcp_servers.yaml, if any. Unset tools are HIGH unless the
         * server declares them read-only (decided where the tool list is known).
         */
        public java.util.Optional<ToolSpec.Risk> configuredRisk(String tool) {
            return java.util.Optional.ofNullable(risks.get(tool));
        }

        @Override
        public String toString() {
            return "Server[name="
                    + name
                    + ", transport="
                    + transport
                    + ", protocol="
                    + protocol
                    + ", command="
                    + command
                    + ", args="
                    + args
                    + ", env="
                    + env.keySet()
                    + ", url="
                    + url
                    + ", headers="
                    + headers.keySet()
                    + ", risks="
                    + risks
                    + "]";
        }
    }

    public McpServersConfig {
        servers = Collections.unmodifiableMap(new LinkedHashMap<>(servers));
    }

    /** Loads the file; a missing or empty file means no servers. */
    public static McpServersConfig load(Path file, UnaryOperator<String> env) {
        if (!Files.isRegularFile(file)) {
            return new McpServersConfig(Map.of());
        }
        JsonNode raw;
        try {
            raw = YAML.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (JacksonException e) {
            throw new ConfigException(FILE, null, "invalid YAML: " + e.getOriginalMessage(), e);
        } catch (IOException e) {
            throw new ConfigException(FILE, null, "cannot read: " + e.getMessage(), e);
        }
        if (raw == null || raw.isMissingNode() || raw.isNull()) {
            return new McpServersConfig(Map.of());
        }
        JsonNode node =
                new SecretResolver(env, file.toAbsolutePath().getParent()).resolve(raw, FILE);
        JsonSchemas.validate(SCHEMA, node, FILE);
        Map<String, Server> servers = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : node.properties()) {
            JsonNode s = e.getValue();
            Map<String, ToolSpec.Risk> risks = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> r : s.path("risk").properties()) {
                risks.put(r.getKey(), ToolSpec.Risk.valueOf(r.getValue().asString()));
            }
            servers.put(
                    e.getKey(),
                    new Server(
                            e.getKey(),
                            Transport.valueOf(
                                    s.path("transport").asString().toUpperCase(Locale.ROOT)),
                            protocol(s.path("protocol").asString("auto")),
                            text(s.path("command")),
                            strings(s.path("args")),
                            map(s.path("env")),
                            text(s.path("url")),
                            map(s.path("headers")),
                            risks));
        }
        return new McpServersConfig(servers);
    }

    private static Protocol protocol(String value) {
        return switch (value) {
            case "2026-07-28" -> Protocol.MODERN;
            case "2025-11-25" -> Protocol.LEGACY;
            default -> Protocol.AUTO;
        };
    }

    private static String text(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node.asString();
    }

    private static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.values().forEach(v -> out.add(v.asString()));
        return out;
    }

    private static Map<String, String> map(JsonNode node) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : node.properties()) {
            out.put(e.getKey(), e.getValue().asString());
        }
        return out;
    }
}
