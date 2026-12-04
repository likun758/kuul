package io.kuul.web;

import io.kuul.core.agent.AgentService;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.memory.LongTermMemory;
import io.kuul.core.memory.MemoryScope;
import io.kuul.core.memory.RecallMode;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.session.InMemorySessionStore;
import io.kuul.core.testing.FakeTool;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.PolicyDecision;
import io.kuul.core.tool.ToolRegistry;
import io.kuul.governance.profile.ProfileRegistry;
import io.kuul.web.controller.AgentController;
import io.kuul.web.controller.MemoryController;
import io.kuul.web.controller.ProfileController;
import io.kuul.web.controller.SessionController;
import io.kuul.web.controller.SystemController;
import io.kuul.web.controller.ToolController;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The whole web layer on fakes: filters, controllers and error handler, no Spring context. */
final class WebFixture {

    static final String KEY = "test-key-123";
    static final String AUTH = "Bearer " + KEY;

    final InMemorySessionStore sessions = new InMemorySessionStore();
    final InMemoryAuditSink audit = new InMemoryAuditSink();
    final AtomicBoolean databaseUp = new AtomicBoolean(true);
    AgentService agent;
    String memoryText = "- likes English";

    final List<KuulTool> tools =
            List.of(
                    FakeTool.returning("http_get", ToolResult.ok("")),
                    FakeTool.of(FakeTool.spec("shell", ToolSpec.Risk.HIGH), in -> null));

    static Profile profile(String name, List<String> channels, List<String> tools) {
        return new Profile(
                name,
                new Profile.Identity(name, "the " + name + " agent", "SOUL.md", null),
                new Profile.ProviderRef("deepseek", null),
                tools,
                null,
                null,
                channels,
                null,
                null);
    }

    final ProfileRegistry profiles =
            new ProfileRegistry(
                    Map.of(
                            "default",
                                    profile("default", List.of("cli", "rest"), List.of("http_get")),
                            "cli-only", profile("cli-only", List.of("cli"), List.of())),
                    List.of());

    MockMvc mvc() {
        ToolRegistry registry =
                new ToolRegistry() {
                    @Override
                    public Optional<KuulTool> find(String name) {
                        return tools.stream().filter(t -> t.spec().name().equals(name)).findFirst();
                    }

                    @Override
                    public List<ToolSpec> all() {
                        return tools.stream().map(KuulTool::spec).toList();
                    }
                };
        LongTermMemory memory =
                new LongTermMemory() {
                    @Override
                    public void append(MemoryScope scope, String entry) {}

                    @Override
                    public String load(MemoryScope scope) {
                        return memoryText;
                    }

                    @Override
                    public List<String> recall(MemoryScope scope, String query, RecallMode mode) {
                        return List.of();
                    }

                    @Override
                    public void truncateIfNeeded(MemoryScope scope) {}
                };
        HealthService health =
                new HealthService(
                        databaseUp::get, Map.of("deepseek", () -> true), Clock.systemUTC());
        return MockMvcBuilders.standaloneSetup(
                        new SessionController(
                                sessions, request -> agent.process(request), profiles),
                        new AgentController(sessions, request -> agent.process(request), profiles),
                        new ProfileController(profiles),
                        new ToolController(
                                registry,
                                (p, t) ->
                                        p.tools().contains(t.name())
                                                ? PolicyDecision.allow()
                                                : PolicyDecision.deny("no"),
                                profiles),
                        new MemoryController(memory, profiles),
                        new SystemController(
                                health,
                                new SystemInfo("1.2.3", () -> Map.of("github", "CONNECTED")),
                                profiles))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter(), new ApiKeyFilter(new ApiKeys(KEY), audit))
                .build();
    }
}
