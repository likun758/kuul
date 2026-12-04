package io.kuul.tool.mcp;

import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.KuulTool;
import io.kuul.governance.config.McpServersConfig;
import io.kuul.tool.ToolRegistryImpl;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * Connects to every server in {@code mcp_servers.yaml} and registers its tools as {@code
 * <server>.<tool>}. Each server picks its connector by {@code protocol}; {@code auto} tries
 * 2026-07-28 first and falls back to 2025-11-25, and keeps that choice until a reconnect.
 * Connecting runs in the background: a server that is down never blocks startup, and it is retried
 * with backoff until it answers. All MCP code lives here and in the connectors.
 */
public final class McpClientService implements AutoCloseable {

    static final Duration FIRST_RETRY = Duration.ofSeconds(1);
    static final Duration MAX_RETRY = Duration.ofSeconds(60);

    private static final Logger LOG = LoggerFactory.getLogger(McpClientService.class);

    private final McpServersConfig config;
    private final ToolRegistryImpl registry;
    private final Duration timeout;
    private final Map<String, McpConnector> connected = new ConcurrentHashMap<>();
    private final Map<String, Boolean> connecting = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * @param config the configured servers
     * @param registry where tools are registered
     * @param timeout per request (connect, list, call)
     */
    public McpClientService(McpServersConfig config, ToolRegistryImpl registry, Duration timeout) {
        this.config = config;
        this.registry = registry;
        this.timeout = timeout;
    }

    /** Starts connecting to every server in the background; returns at once. */
    public void start() {
        for (McpServersConfig.Server server : config.servers().values()) {
            reconnect(server.name());
        }
    }

    /** The protocol a server is connected with, or empty while it is not connected. */
    public Optional<String> protocol(String server) {
        return Optional.ofNullable(connected.get(server)).map(McpConnector::protocol);
    }

    /** Waits until a server is connected (tests, status). */
    public boolean awaitConnected(String server, Duration max) throws InterruptedException {
        long end = System.nanoTime() + max.toNanos();
        while (System.nanoTime() < end) {
            if (connected.containsKey(server)) {
                return true;
            }
            Thread.sleep(50);
        }
        return connected.containsKey(server);
    }

    ToolResult call(String server, String tool, JsonNode arguments) {
        McpConnector connector = connected.get(server);
        if (connector == null) {
            return ToolResult.error("MCP server " + server + " is not connected yet", true);
        }
        try {
            return connector.call(tool, arguments, timeout);
        } catch (McpConnectionException e) {
            LOG.warn("MCP server {} broke during a call; reconnecting", server);
            if (connected.remove(server, connector)) {
                connector.close();
            }
            reconnect(server);
            // a call that may already have run is not retried blindly (side effects)
            return ToolResult.error(
                    "MCP server " + server + " is unavailable: " + e.getMessage(),
                    !e.maybeExecuted());
        }
    }

    private void reconnect(String name) {
        if (closed.get() || connecting.putIfAbsent(name, Boolean.TRUE) != null) {
            return;
        }
        McpServersConfig.Server server = config.servers().get(name);
        Thread.ofVirtual()
                .name("kuul-mcp-" + name)
                .start(() -> {
                    try {
                        connectWithBackoff(server);
                    } finally {
                        connecting.remove(name);
                    }
                });
    }

    private void connectWithBackoff(McpServersConfig.Server server) {
        Duration wait = FIRST_RETRY;
        while (!closed.get()) {
            McpConnector connector = null;
            try {
                connector = connect(server);
                List<KuulTool> tools =
                        connector.listTools().stream()
                                .<KuulTool>map(
                                        t -> new McpTool(server.name(), t, risk(server, t), this))
                                .toList();
                registry.replaceNamespace(server.name(), tools);
                connected.put(server.name(), connector);
                LOG.info(
                        "MCP server {} connected ({}), {} tools",
                        server.name(),
                        connector.protocol(),
                        tools.size());
                if (closed.get()) {
                    connector.close();
                }
                return;
            } catch (RuntimeException e) {
                // never leave a half-open connection (or its process) behind, and keep retrying
                if (connector != null) {
                    try {
                        connector.close();
                    } catch (RuntimeException closeError) {
                        LOG.debug("closing a failed MCP connection failed", closeError);
                    }
                }
                LOG.warn(
                        "MCP server {} unavailable, retrying in {}: {}",
                        server.name(),
                        wait,
                        e.getMessage());
            }
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            wait = wait.multipliedBy(2).compareTo(MAX_RETRY) > 0 ? MAX_RETRY : wait.multipliedBy(2);
        }
    }

    /**
     * A tool's risk: as configured in mcp_servers.yaml; otherwise LOW only when the server declares
     * it read-only, else HIGH (granted by name only, never through a wildcard).
     */
    static ToolSpec.Risk risk(McpServersConfig.Server server, RemoteTool tool) {
        return server.configuredRisk(tool.name())
                .orElse(tool.readOnly() ? ToolSpec.Risk.LOW : ToolSpec.Risk.HIGH);
    }

    private McpConnector connect(McpServersConfig.Server server) {
        return switch (server.protocol()) {
            case MODERN -> ModernMcpConnector.connect(server, timeout);
            case LEGACY -> LegacyMcpConnector.connect(server, timeout);
            case AUTO -> {
                try {
                    yield ModernMcpConnector.connect(server, timeout);
                } catch (McpConnectionException e) {
                    LOG.info(
                            "MCP server {} does not speak {}; falling back to {}",
                            server.name(),
                            ModernMcpConnector.PROTOCOL,
                            LegacyMcpConnector.PROTOCOL);
                    yield LegacyMcpConnector.connect(server, timeout);
                }
            }
        };
    }

    @Override
    public void close() {
        closed.set(true);
        for (McpConnector c : connected.values()) {
            try {
                c.close();
            } catch (RuntimeException e) {
                LOG.debug("closing an MCP connection failed", e);
            }
        }
        connected.clear();
    }
}
