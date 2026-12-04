package io.kuul.core.engine;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.CallContext;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.audit.Redaction;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.AgentResponse.StopReason;
import io.kuul.core.model.Message;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.core.provider.ProviderService;
import io.kuul.core.testing.FakeTool;
import io.kuul.core.testing.ScriptedProvider;
import io.kuul.core.tool.ArgumentValidator;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.PolicyDecision;
import io.kuul.core.tool.PolicyGuard;
import io.kuul.core.tool.SandboxChecker;
import io.kuul.core.tool.SandboxDecision;
import io.kuul.core.tool.ToolExecutor;
import io.kuul.core.tool.ToolRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReActLoopTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ScriptedProvider model = new ScriptedProvider("deepseek");
    private final Map<String, KuulTool> tools = new LinkedHashMap<>();
    private final InMemoryToolInvocationRecorder invocations = new InMemoryToolInvocationRecorder();
    private final List<Message> persisted = new ArrayList<>();
    private Duration deadline = Duration.ofSeconds(10);

    private final ProviderRegistry providers =
            new ProviderRegistry() {
                @Override
                public ProviderService get(String name) {
                    if (!"deepseek".equals(name)) {
                        throw new IllegalArgumentException("unknown provider " + name);
                    }
                    return model;
                }

                @Override
                public Set<String> names() {
                    return Set.of("deepseek");
                }
            };

    private Profile profile(List<String> granted, int maxIterations, String provider) {
        return new Profile(
                "default",
                null,
                new Profile.ProviderRef(provider, 0.2),
                granted,
                null,
                null,
                null,
                null,
                new Profile.Settings(maxIterations, 20));
    }

    private AgentResponse run(Profile profile) {
        ToolRegistry registry =
                new ToolRegistry() {
                    @Override
                    public Optional<KuulTool> find(String name) {
                        return Optional.ofNullable(tools.get(name));
                    }

                    @Override
                    public List<ToolSpec> all() {
                        return tools.values().stream().map(KuulTool::spec).toList();
                    }
                };
        PolicyGuard exact =
                (p, t) ->
                        p.tools().contains(t.name())
                                ? PolicyDecision.allow()
                                : PolicyDecision.deny("tool '" + t.name() + "' is not granted");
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
        ToolExecutor executor =
                new ToolExecutor(
                        registry,
                        exact,
                        ArgumentValidator.acceptAll(),
                        open,
                        invocations,
                        new InMemoryAuditSink(),
                        Redaction.none(),
                        new ToolExecutor.Limits(Duration.ofSeconds(5), 10_000),
                        d -> {});
        AgentPrompt prompt =
                new AgentPrompt(
                        List.of(Message.system("you are a helper"), Message.user("weather?")),
                        registry.all());
        return new ReActLoop(providers, executor)
                .run(
                        new ReActLoop.Run(
                                profile,
                                prompt,
                                new CallContext("trace-1", "s-1", "default", "alice", "alice"),
                                deadline),
                        persisted::addAll);
    }

    private static ToolCall call(String id, String name) {
        return ToolCall.of(id, name, JSON.readTree("{\"city\":\"Beijing\"}"));
    }

    @Test
    void finalAnswerOnTheFirstIteration() {
        model.thenAnswer("It is sunny.");

        AgentResponse r = run(profile(List.of(), 10, "deepseek"));

        assertThat(r.stopReason()).isEqualTo(StopReason.FINAL_ANSWER);
        assertThat(r.content()).isEqualTo("It is sunny.");
        assertThat(r.iterations()).isEqualTo(1);
        assertThat(r.traceId()).isEqualTo("trace-1");
        assertThat(persisted).hasSize(1);
        assertThat(persisted.get(0).role()).isEqualTo(Message.Role.ASSISTANT);
        assertThat(model.requests().get(0).temperature()).isEqualTo(0.2);
        assertThat(model.requests().get(0).context().traceId()).isEqualTo("trace-1");
    }

    @Test
    void oneToolCallThenAnswer() {
        FakeTool weather = FakeTool.returning("weather", ToolResult.ok("sunny 21C"));
        tools.put("weather", weather);
        model.thenCallTools(call("c1", "weather")).thenAnswer("Sunny, 21C.");

        AgentResponse r = run(profile(List.of("weather"), 10, "deepseek"));

        assertThat(r.stopReason()).isEqualTo(StopReason.FINAL_ANSWER);
        assertThat(r.content()).isEqualTo("Sunny, 21C.");
        assertThat(r.iterations()).isEqualTo(2);
        assertThat(r.toolCalls())
                .containsExactly(
                        new AgentResponse.ToolCallSummary("weather", ToolResult.Status.OK));
        assertThat(weather.inputs()).hasSize(1);
        // second request carries the assistant tool call and the fenced tool result
        List<Message> second = model.requests().get(1).messages();
        Message assistant = second.get(second.size() - 2);
        Message toolMsg = second.get(second.size() - 1);
        assertThat(assistant.toolCalls()).extracting(ToolCall::id).containsExactly("c1");
        assertThat(toolMsg.role()).isEqualTo(Message.Role.TOOL);
        assertThat(toolMsg.toolCallId()).isEqualTo("c1");
        assertThat(toolMsg.content())
                .startsWith("<<<TOOL_OUTPUT name=weather status=OK>>>")
                .contains("sunny 21C");
        // the full chain is persisted: assistant(tool_calls), tool result, final answer
        assertThat(persisted)
                .extracting(Message::role)
                .containsExactly(Message.Role.ASSISTANT, Message.Role.TOOL, Message.Role.ASSISTANT);
    }

    @Test
    void severalToolCallsRunInOrder() {
        List<String> order = new ArrayList<>();
        for (String name : List.of("a", "b", "c")) {
            tools.put(
                    name,
                    FakeTool.of(
                            FakeTool.spec(name, ToolSpec.Risk.LOW),
                            in -> {
                                order.add(name);
                                return ToolResult.ok(name);
                            }));
        }
        model.thenCallTools(call("1", "a"), call("2", "b"), call("3", "c")).thenAnswer("done");

        AgentResponse r = run(profile(List.of("a", "b", "c"), 10, "deepseek"));

        assertThat(order).containsExactly("a", "b", "c");
        assertThat(r.toolCalls())
                .extracting(AgentResponse.ToolCallSummary::name)
                .containsExactly("a", "b", "c");
        List<Message> second = model.requests().get(1).messages();
        assertThat(second.subList(second.size() - 3, second.size()))
                .extracting(Message::toolCallId)
                .containsExactly("1", "2", "3");
    }

    @Test
    void stopsAtMaxIterations() {
        tools.put("weather", FakeTool.returning("weather", ToolResult.ok("sunny")));
        for (int i = 0; i < 5; i++) {
            model.thenCallTools(call("c" + i, "weather"));
        }

        AgentResponse r = run(profile(List.of("weather"), 3, "deepseek"));

        assertThat(r.stopReason()).isEqualTo(StopReason.MAX_ITERATIONS);
        assertThat(r.iterations()).isEqualTo(3);
        assertThat(model.requests()).hasSize(3);
        assertThat(r.content()).contains("3");
    }

    @Test
    void stopsWhenTheDeadlinePasses() {
        deadline = Duration.ofMillis(150);
        tools.put(
                "slow",
                FakeTool.returning("slow", ToolResult.ok("x")).withDelay(Duration.ofMillis(300)));
        model.thenCallTools(call("c1", "slow")).thenAnswer("never reached");

        AgentResponse r = run(profile(List.of("slow"), 10, "deepseek"));

        assertThat(r.stopReason()).isEqualTo(StopReason.DEADLINE_EXCEEDED);
        assertThat(model.requests()).hasSize(1);
    }

    @Test
    void providerFailureStopsWithProviderError() {
        model.thenFail("503 Service Unavailable");

        AgentResponse r = run(profile(List.of(), 10, "deepseek"));

        assertThat(r.stopReason()).isEqualTo(StopReason.PROVIDER_ERROR);
        assertThat(r.content()).contains("deepseek").contains("trace-1");
        assertThat(persisted).isEmpty();
    }

    @Test
    void unknownProviderIsAProviderErrorNotAnException() {
        AgentResponse r = run(profile(List.of(), 10, "nope"));

        assertThat(r.stopReason()).isEqualTo(StopReason.PROVIDER_ERROR);
    }

    @Test
    void deniedToolResultIsFedBackToTheModel() {
        FakeTool writer = FakeTool.returning("write_file", ToolResult.ok("written"));
        tools.put("write_file", writer);
        model.thenCallTools(call("c1", "write_file")).thenAnswer("I cannot write files.");

        AgentResponse r = run(profile(List.of(), 10, "deepseek"));

        assertThat(writer.inputs()).isEmpty();
        assertThat(r.stopReason()).isEqualTo(StopReason.FINAL_ANSWER);
        assertThat(r.toolCalls())
                .containsExactly(
                        new AgentResponse.ToolCallSummary("write_file", ToolResult.Status.DENIED));
        List<Message> second = model.requests().get(1).messages();
        assertThat(second.get(second.size() - 1).content())
                .contains("status=DENIED")
                .contains("not granted");
    }

    @Test
    void toolExceptionDoesNotEscapeTheLoop() {
        tools.put("boom", FakeTool.throwing("boom", new IllegalStateException("kaput")));
        model.thenCallTools(call("c1", "boom")).thenAnswer("The tool failed.");

        AgentResponse r = run(profile(List.of("boom"), 10, "deepseek"));

        assertThat(r.stopReason()).isEqualTo(StopReason.FINAL_ANSWER);
        assertThat(r.toolCalls())
                .containsExactly(
                        new AgentResponse.ToolCallSummary("boom", ToolResult.Status.ERROR));
    }

    @Test
    void aFailingPersistenceCallbackIsNotAnEscapingException() {
        model.thenAnswer("hi");
        ReActLoop loop =
                new ReActLoop(
                        providers,
                        new ToolExecutor(
                                new ToolRegistry() {
                                    @Override
                                    public Optional<KuulTool> find(String name) {
                                        return Optional.empty();
                                    }

                                    @Override
                                    public List<ToolSpec> all() {
                                        return List.of();
                                    }
                                },
                                (p, t) -> PolicyDecision.allow(),
                                ArgumentValidator.acceptAll(),
                                openSandbox(),
                                invocations,
                                new InMemoryAuditSink(),
                                Redaction.none(),
                                new ToolExecutor.Limits(Duration.ofSeconds(1), 1000)));

        AgentResponse r =
                loop.run(
                        new ReActLoop.Run(
                                profile(List.of(), 10, "deepseek"),
                                new AgentPrompt(List.of(Message.user("hi")), List.of()),
                                new CallContext("trace-1", "s-1", "default", "alice", "alice"),
                                deadline),
                        msgs -> {
                            throw new IllegalStateException("store down");
                        });

        assertThat(r.stopReason()).isEqualTo(StopReason.FINAL_ANSWER);
        assertThat(r.content()).isEqualTo("hi");
    }

    private static SandboxChecker openSandbox() {
        return new SandboxChecker() {
            @Override
            public SandboxDecision check(Profile p, ToolSpec t, JsonNode in) {
                return SandboxDecision.allow();
            }

            @Override
            public SandboxDecision checkRedirect(Profile p, ToolSpec t, URI target) {
                return SandboxDecision.allow();
            }
        };
    }

    @Test
    void aBatchOfSlowToolsCannotOverrunTheDeadline() {
        deadline = Duration.ofMillis(300);
        tools.put(
                "slow",
                FakeTool.returning("slow", ToolResult.ok("x")).withDelay(Duration.ofSeconds(3)));
        model.thenCallTools(call("1", "slow"), call("2", "slow"), call("3", "slow"))
                .thenAnswer("never reached");

        long start = System.nanoTime();
        AgentResponse r = run(profile(List.of("slow"), 10, "deepseek"));
        long tookMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(r.stopReason()).isEqualTo(StopReason.DEADLINE_EXCEEDED);
        assertThat(tookMs).isLessThan(2000);
        // every call was answered and recorded, even those that never ran
        assertThat(invocations.invocations()).hasSize(3);
        assertThat(persisted).filteredOn(m -> m.role() == Message.Role.TOOL).hasSize(3);
    }
}
