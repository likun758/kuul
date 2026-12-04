package io.kuul.boot;

import io.kuul.core.agent.AgentService;
import io.kuul.core.audit.InMemoryLlmCallRecorder;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.engine.AgentServiceImpl;
import io.kuul.core.engine.ContextLoader;
import io.kuul.core.engine.PromptBuilder;
import io.kuul.core.engine.ReActLoop;
import io.kuul.core.memory.MemoryService;
import io.kuul.core.model.Profile;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.core.session.InMemorySessionStore;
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
import io.kuul.memory.MemoryTools;
import io.kuul.provider.ProviderRegistryImpl;
import io.kuul.tool.BuiltinToolAdapter;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.tool.builtin.FileTools;
import io.kuul.tool.builtin.HttpTools;
import io.kuul.tool.builtin.ShellTool;
import io.kuul.tool.mcp.McpClientService;
import io.kuul.tool.plugin.PluginToolScanner;
import io.kuul.tool.sandbox.SandboxCheckerImpl;
import java.nio.file.Path;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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

    /** In memory until US-5 stores call records in SQLite. */
    @Bean
    public InMemoryLlmCallRecorder llmCallRecorder() {
        return new InMemoryLlmCallRecorder();
    }

    /** In memory until US-5 stores tool call records in SQLite. */
    @Bean
    public InMemoryToolInvocationRecorder toolInvocationRecorder() {
        return new InMemoryToolInvocationRecorder();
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
            InMemoryLlmCallRecorder llmCalls,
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
            InMemoryToolInvocationRecorder invocations,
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

    /** In memory until US-5 stores sessions in SQLite. */
    @Bean
    public InMemorySessionStore sessionStore() {
        return new InMemorySessionStore();
    }

    @Bean
    public AgentService agentService(
            KuulConfig config,
            Workspace workspace,
            ProfileRegistry profiles,
            InMemorySessionStore sessions,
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
}
