package io.kuul.boot;

import io.kuul.core.agent.AgentService;
import io.kuul.core.audit.InMemoryLlmCallRecorder;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.engine.AgentServiceImpl;
import io.kuul.core.engine.ContextLoader;
import io.kuul.core.engine.PromptBuilder;
import io.kuul.core.engine.ReActLoop;
import io.kuul.core.memory.HistoryWindowMemoryService;
import io.kuul.core.memory.MemoryService;
import io.kuul.core.model.Profile;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.core.session.InMemorySessionStore;
import io.kuul.core.session.SessionLocks;
import io.kuul.core.tool.ToolExecutor;
import io.kuul.governance.audit.JsonlAuditSink;
import io.kuul.governance.audit.Redactor;
import io.kuul.governance.config.ConfigLoader;
import io.kuul.governance.config.KuulConfig;
import io.kuul.governance.policy.PolicyGuardImpl;
import io.kuul.governance.profile.ProfileLoader;
import io.kuul.governance.profile.ProfileRegistry;
import io.kuul.governance.schema.JsonSchemaArgumentValidator;
import io.kuul.provider.ProviderRegistryImpl;
import io.kuul.tool.BuiltinToolAdapter;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.tool.builtin.FileTools;
import io.kuul.tool.builtin.HttpTools;
import io.kuul.tool.sandbox.SandboxCheckerImpl;
import java.nio.file.Path;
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

    @Bean
    public ToolRegistryImpl toolRegistry(KuulConfig config, Workspace workspace) {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(BuiltinToolAdapter.from(new HttpTools(config.sandbox())));
        registry.registerAll(BuiltinToolAdapter.from(new FileTools(workspace.projectDir())));
        return registry;
    }

    @Bean
    public PolicyGuardImpl policyGuard() {
        return new PolicyGuardImpl();
    }

    @Bean
    public ToolExecutor toolExecutor(
            KuulConfig config,
            Workspace workspace,
            ToolRegistryImpl tools,
            PolicyGuardImpl policy,
            InMemoryToolInvocationRecorder invocations,
            JsonlAuditSink audit,
            Redactor redactor) {
        return new ToolExecutor(
                tools,
                policy,
                new JsonSchemaArgumentValidator(),
                new SandboxCheckerImpl(config.sandbox(), workspace.projectDir(), workspace.root()),
                invocations,
                audit,
                redactor,
                new ToolExecutor.Limits(
                        config.agent().toolTimeout(),
                        ToolExecutor.Limits.DEFAULT_MAX_OUTPUT_CHARS));
    }

    // ── engine ───────────────────────────────────────────────────────────

    /** Until US-3: the last {@code max_history_turns} turns, no long-term memory. */
    @Bean
    public MemoryService memoryService(ProfileRegistry profiles) {
        return new HistoryWindowMemoryService(name ->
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
