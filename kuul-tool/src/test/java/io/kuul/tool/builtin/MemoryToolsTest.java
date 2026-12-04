package io.kuul.tool.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.CallContext;
import io.kuul.core.audit.AuditEvent;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.audit.Redaction;
import io.kuul.core.audit.ToolInvocation;
import io.kuul.core.memory.MemoryScope;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.model.UserId;
import io.kuul.core.tool.ArgumentValidator;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.PolicyDecision;
import io.kuul.core.tool.SandboxChecker;
import io.kuul.core.tool.SandboxDecision;
import io.kuul.core.tool.ToolContext;
import io.kuul.core.tool.ToolExecutor;
import io.kuul.core.tool.ToolRegistry;
import io.kuul.memory.FileLongTermMemory;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MemoryToolsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path root;

    private FileLongTermMemory memory;
    private List<KuulTool> tools;
    private final InMemoryToolInvocationRecorder invocations = new InMemoryToolInvocationRecorder();
    private final InMemoryAuditSink audit = new InMemoryAuditSink();
    private ToolExecutor executor;

    @BeforeEach
    void setUp() {
        memory = new FileLongTermMemory(root, Clock.systemUTC());
        tools = MemoryTools.all(memory);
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
        SandboxChecker open =
                new SandboxChecker() {
                    @Override
                    public SandboxDecision check(Profile p, ToolSpec t, JsonNode in) {
                        return SandboxDecision.allow();
                    }

                    @Override
                    public SandboxDecision checkRedirect(Profile p, ToolSpec t, URI target) {
                        return SandboxDecision.allow();
                    }
                };
        executor =
                new ToolExecutor(
                        registry,
                        (p, t) ->
                                p.tools().contains(t.name())
                                        ? PolicyDecision.allow()
                                        : PolicyDecision.deny("not granted"),
                        ArgumentValidator.acceptAll(),
                        open,
                        invocations,
                        audit,
                        Redaction.none(),
                        new ToolExecutor.Limits(Duration.ofSeconds(5), 10_000));
    }

    private static ToolContext ctx(String user, List<String> granted) {
        Profile profile =
                new Profile(
                        "default",
                        null,
                        new Profile.ProviderRef("p", null),
                        granted,
                        null,
                        null,
                        null,
                        null,
                        null);
        return new ToolContext(profile, new CallContext("t-1", "s-1", "default", user, user));
    }

    private ToolResult call(String tool, String args, ToolContext ctx) {
        return executor.execute(ToolCall.of("c1", tool, JSON.readTree(args)), ctx);
    }

    @Test
    void bothToolsAreLowRiskBuiltins() {
        assertThat(tools)
                .extracting(t -> t.spec().name())
                .containsExactly("save_memory", "recall_memory");
        assertThat(tools)
                .allSatisfy(t -> {
                    assertThat(t.spec().risk()).isEqualTo(ToolSpec.Risk.LOW);
                    assertThat(t.spec().source()).isEqualTo(ToolSpec.Source.BUILTIN);
                    assertThat(t.spec().inputSchema().path("required").toString())
                            .isNotEqualTo("[]");
                });
    }

    @Test
    void saveThenRecallThroughThePipeline() {
        ToolContext alice = ctx("alice", List.of("save_memory", "recall_memory"));

        ToolResult saved = call("save_memory", "{\"content\":\"Reports in English\"}", alice);
        ToolResult recalled = call("recall_memory", "{\"query\":\"english\"}", alice);

        assertThat(saved.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(recalled.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(recalled.content()).contains("Reports in English");
        assertThat(invocations.invocations())
                .extracting(ToolInvocation::toolName)
                .containsExactly("save_memory", "recall_memory");
        assertThat(audit.events())
                .extracting(AuditEvent::action)
                .containsOnly(AuditEvent.Action.TOOL_CALL);
    }

    @Test
    void deniedWhenNotGrantedAndNothingIsWritten() {
        ToolResult r = call("save_memory", "{\"content\":\"x\"}", ctx("alice", List.of()));

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(memory.load(new MemoryScope("default", UserId.of("alice")))).isEmpty();
        assertThat(audit.events())
                .extracting(AuditEvent::action)
                .containsExactly(AuditEvent.Action.POLICY_DENIED);
        assertThat(invocations.invocations()).hasSize(1);
    }

    @Test
    void scopeComesFromTheCallContextNeverFromArguments() {
        ToolContext alice = ctx("alice", List.of("save_memory"));

        call("save_memory", "{\"content\":\"mine\",\"user\":\"bob\",\"profile\":\"ops\"}", alice);

        assertThat(memory.load(new MemoryScope("default", UserId.of("alice")))).contains("mine");
        assertThat(memory.load(new MemoryScope("default", UserId.of("bob")))).isEmpty();
        assertThat(memory.load(new MemoryScope("ops", UserId.of("alice")))).isEmpty();
    }

    @Test
    void recallWithNoMatchSaysSo() {
        ToolResult r =
                call(
                        "recall_memory",
                        "{\"query\":\"tea\"}",
                        ctx("alice", List.of("recall_memory")));

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(r.content()).contains("no memory");
    }
}
