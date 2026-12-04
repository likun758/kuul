package io.kuul.boot;

import io.kuul.core.agent.AgentService;
import io.kuul.core.engine.AgentServiceImpl;
import io.kuul.core.engine.ContextLoader;
import io.kuul.core.engine.PromptBuilder;
import io.kuul.core.engine.ReActLoop;
import io.kuul.core.memory.MemoryService;
import io.kuul.core.model.Profile;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.core.session.SessionLocks;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.ToolExecutor;
import io.kuul.governance.audit.JsonlAuditSink;
import io.kuul.governance.audit.Redactor;
import io.kuul.governance.config.ConfigLoader;
import io.kuul.governance.config.KuulConfig;
import io.kuul.governance.config.McpServersConfig;
import io.kuul.governance.policy.PolicyGuardImpl;
import io.kuul.governance.profile.ProfileLoader;
import io.kuul.governance.profile.ProfileRegistry;
import io.kuul.governance.schema.JsonSchemaArgumentValidator;
import io.kuul.memory.FileLongTermMemory;
import io.kuul.memory.MemoryServiceImpl;
import io.kuul.provider.ProviderRegistryImpl;
import io.kuul.storage.JdbcLlmCallRecorder;
import io.kuul.storage.JdbcSessionStore;
import io.kuul.storage.JdbcToolInvocationRecorder;
import io.kuul.storage.KuulDatabase;
import io.kuul.storage.SessionArchiver;
import io.kuul.tool.BuiltinToolAdapter;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.tool.builtin.FileTools;
import io.kuul.tool.builtin.HttpTools;
import io.kuul.tool.builtin.MemoryTools;
import io.kuul.tool.builtin.ShellTool;
import io.kuul.tool.mcp.McpClientService;
import io.kuul.tool.plugin.PluginToolScanner;
import io.kuul.tool.sandbox.SandboxCheckerImpl;
import io.kuul.web.ApiKeyFilter;
import io.kuul.web.ApiKeys;
import io.kuul.web.CorsSupport;
import io.kuul.web.HealthService;
import io.kuul.web.SystemInfo;
import io.kuul.web.TraceIdFilter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Explicit wiring of kuul's beans. Providers are created in code from kuul.yaml and held in a name
 * → instance map (constitution VI); tools are registered by hand; nothing is discovered by bean
 * type. Every tool call goes through the one {@link ToolExecutor} (constitution V).
 */
@Configuration(proxyBeanMethods = false)
public class KuulConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(KuulConfiguration.class);

    /**
     * Workspace root; {@code kuul.workspace} is set from {@code --workspace} (default {@code
     * .kuul}).
     */
    @Bean
    public Workspace workspace(@Value("${kuul.workspace:.kuul}") String root) {
        return new Workspace(Path.of(root));
    }

    @Bean
    public KuulConfig kuulConfig(Workspace workspace) {
        return new ConfigLoader().load(workspace.kuulYaml());
    }

    // ── records and audit ────────────────────────────────────────────────

    /** {@code data/kuul.db}: sessions and call records (SQLite, WAL, Flyway-migrated). */
    @Bean(destroyMethod = "close")
    public KuulDatabase kuulDatabase(Workspace workspace) {
        return KuulDatabase.open(workspace.databaseFile());
    }

    @Bean
    public JdbcLlmCallRecorder llmCallRecorder(KuulDatabase db) {
        return new JdbcLlmCallRecorder(db);
    }

    @Bean
    public JdbcToolInvocationRecorder toolInvocationRecorder(KuulDatabase db) {
        return new JdbcToolInvocationRecorder(db);
    }

    @Bean
    public Redactor redactor() {
        return new Redactor();
    }

    @Bean
    public JsonlAuditSink auditSink(Workspace workspace, Redactor redactor) {
        return new JsonlAuditSink(workspace.auditDir(), redactor);
    }

    // ── providers and profiles ───────────────────────────────────────────

    @Bean
    public ProviderRegistry providerRegistry(
            KuulConfig config,
            JdbcLlmCallRecorder llmCalls,
            JsonlAuditSink audit,
            Redactor redactor) {
        return new ProviderRegistryImpl(config.providers().values(), llmCalls, audit, redactor);
    }

    @Bean
    public ProfileRegistry profileRegistry(KuulConfig config, Workspace workspace) {
        return ProfileRegistry.load(new ProfileLoader(config, workspace.root()));
    }

    // ── tools and governance ─────────────────────────────────────────────

    /** {@code memory/<profile>/<user>/MEMORY.md}; dates use the server's time zone. */
    @Bean
    public FileLongTermMemory longTermMemory(Workspace workspace) {
        return new FileLongTermMemory(workspace.memoryDir(), Clock.systemDefaultZone());
    }

    @Bean(destroyMethod = "close")
    public PluginToolScanner pluginToolScanner(Workspace workspace) {
        return new PluginToolScanner(workspace.pluginsDir());
    }

    /** Built-in, memory and plugin tools; MCP tools are added by {@link McpClientService}. */
    @Bean
    public ToolRegistryImpl toolRegistry(
            KuulConfig config,
            Workspace workspace,
            FileLongTermMemory memory,
            SandboxCheckerImpl sandbox,
            PluginToolScanner plugins) {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(BuiltinToolAdapter.from(new HttpTools(config.sandbox(), sandbox)));
        registry.registerAll(
                BuiltinToolAdapter.from(new FileTools(workspace.projectDir(), config.sandbox())));
        registry.registerAll(
                BuiltinToolAdapter.from(new ShellTool(config.sandbox(), workspace.projectDir())));
        registry.registerAll(MemoryTools.all(memory));
        for (KuulTool tool : plugins.scan()) {
            try {
                registry.register(tool);
            } catch (IllegalStateException e) {
                LOG.warn("plugin tool {} skipped: {}", tool.spec().name(), e.getMessage());
            }
        }
        return registry;
    }

    @Bean
    public McpServersConfig mcpServersConfig(Workspace workspace) {
        return McpServersConfig.load(workspace.mcpServersYaml(), System::getenv);
    }

    /** Connects in the background; a server that is down never blocks startup. */
    @Bean(destroyMethod = "close")
    public McpClientService mcpClientService(
            McpServersConfig servers, ToolRegistryImpl tools, KuulConfig config) {
        McpClientService service =
                new McpClientService(servers, tools, config.agent().toolTimeout());
        service.start();
        return service;
    }

    @Bean
    public PolicyGuardImpl policyGuard() {
        return new PolicyGuardImpl();
    }

    /** The global sandbox; the workspace itself is never reachable by file tools. */
    @Bean
    public SandboxCheckerImpl sandboxChecker(KuulConfig config, Workspace workspace) {
        return new SandboxCheckerImpl(config.sandbox(), workspace.projectDir(), workspace.root());
    }

    @Bean
    public ToolExecutor toolExecutor(
            KuulConfig config,
            SandboxCheckerImpl sandbox,
            ToolRegistryImpl tools,
            PolicyGuardImpl policy,
            JdbcToolInvocationRecorder invocations,
            JsonlAuditSink audit,
            Redactor redactor) {
        return new ToolExecutor(
                tools,
                policy,
                new JsonSchemaArgumentValidator(),
                sandbox,
                invocations,
                audit,
                redactor,
                new ToolExecutor.Limits(
                        config.agent().toolTimeout(),
                        ToolExecutor.Limits.DEFAULT_MAX_OUTPUT_CHARS));
    }

    // ── engine ───────────────────────────────────────────────────────────

    /** History window plus the long-term memory of the session's (profile, user). */
    @Bean
    public MemoryService memoryService(ProfileRegistry profiles, FileLongTermMemory memory) {
        return new MemoryServiceImpl(
                memory,
                name ->
                        profiles.find(name)
                                .map(p -> p.settings().maxHistoryTurns())
                                .orElse(Profile.Settings.DEFAULT_MAX_HISTORY_TURNS));
    }

    @Bean
    public JdbcSessionStore sessionStore(KuulDatabase db) {
        return new JdbcSessionStore(db);
    }

    /** Archives sessions idle longer than {@code session.idle_timeout}, checked every minute. */
    @Bean(destroyMethod = "close")
    public SessionArchiver sessionArchiver(JdbcSessionStore sessions, KuulConfig config) {
        return new SessionArchiver(sessions, config.session().idleTimeout(), Clock.systemUTC())
                .start(Duration.ofMinutes(1));
    }

    @Bean
    public AgentService agentService(
            KuulConfig config,
            Workspace workspace,
            ProfileRegistry profiles,
            JdbcSessionStore sessions,
            MemoryService memory,
            ToolRegistryImpl tools,
            PolicyGuardImpl policy,
            ProviderRegistry providers,
            ToolExecutor executor) {
        return new AgentServiceImpl(
                profiles,
                sessions,
                new SessionLocks(),
                memory,
                new ContextLoader(workspace.root()),
                new PromptBuilder(tools, policy),
                new ReActLoop(providers, executor),
                config.agent().deadline());
    }

    // ── web ──────────────────────────────────────────────────────────────

    /**
     * API keys from {@code KUUL_API_KEYS} (read through Spring's environment, which includes the
     * process environment); only their ids are ever recorded.
     */
    @Bean
    public ApiKeys apiKeys(@Value("${KUUL_API_KEYS:}") String keys) {
        return new ApiKeys(keys);
    }

    /** Runs first: every request gets a trace id (MDC + {@code X-Trace-Id}). */
    @Bean
    public FilterRegistrationBean<TraceIdFilter> traceIdFilter() {
        FilterRegistrationBean<TraceIdFilter> r = new FilterRegistrationBean<>(new TraceIdFilter());
        r.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return r;
    }

    /**
     * Runs second, only when {@code server.cors.allowed_origins} is set: answers preflight before
     * authentication and refuses origins not listed.
     */
    @Bean
    public FilterRegistrationBean<jakarta.servlet.Filter> corsFilter(KuulConfig config) {
        List<String> origins = config.server().corsAllowedOrigins();
        FilterRegistrationBean<jakarta.servlet.Filter> r =
                origins.isEmpty()
                        ? new FilterRegistrationBean<>(
                                (req, res, chain) -> chain.doFilter(req, res))
                        : new FilterRegistrationBean<>(CorsSupport.filter(origins));
        r.setEnabled(!origins.isEmpty());
        r.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return r;
    }

    /** Runs third: API key check and one {@code api_access} audit event per request. */
    @Bean
    public FilterRegistrationBean<ApiKeyFilter> apiKeyFilter(ApiKeys keys, JsonlAuditSink audit) {
        FilterRegistrationBean<ApiKeyFilter> r =
                new FilterRegistrationBean<>(new ApiKeyFilter(keys, audit));
        r.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        return r;
    }

    /** Database (a query) and each provider (its host answers on TCP), cached for 30 s. */
    @Bean
    public HealthService healthService(KuulDatabase db, KuulConfig config) {
        Map<String, BooleanSupplier> providers = new LinkedHashMap<>();
        for (KuulConfig.ProviderConfig p : config.providers().values()) {
            providers.put(p.name(), () -> reachable(p.baseUrl()));
        }
        return new HealthService(
                () -> db.jdbc().sql("select 1").query(Integer.class).single() == 1,
                providers,
                Clock.systemUTC());
    }

    @Bean
    public SystemInfo systemInfo(McpServersConfig servers, McpClientService mcp) {
        String version = KuulConfiguration.class.getPackage().getImplementationVersion();
        return new SystemInfo(
                version == null ? "dev" : version,
                () -> {
                    Map<String, String> out = new LinkedHashMap<>();
                    for (String name : servers.servers().keySet()) {
                        out.put(
                                name,
                                mcp.protocol(name).isPresent() ? "CONNECTED" : "RECONNECTING");
                    }
                    return out;
                });
    }

    /** True when something accepts a TCP connection at the URL's host and port within 2 s. */
    static boolean reachable(String url) {
        URI uri = URI.create(url);
        int port = uri.getPort() > 0 ? uri.getPort() : "https".equals(uri.getScheme()) ? 443 : 80;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(uri.getHost(), port), 2000);
            return true;
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }
}
