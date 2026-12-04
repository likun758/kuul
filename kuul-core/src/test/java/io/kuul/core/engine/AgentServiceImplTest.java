package io.kuul.core.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.TraceContext;
import io.kuul.core.agent.AgentException;
import io.kuul.core.agent.SessionBusyException;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.audit.Redaction;
import io.kuul.core.memory.HistoryWindowMemoryService;
import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Channel;
import io.kuul.core.model.Message;
import io.kuul.core.model.Profile;
import io.kuul.core.model.Session;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.model.UserId;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import io.kuul.core.provider.ProviderService;
import io.kuul.core.session.InMemorySessionStore;
import io.kuul.core.session.SessionLocks;
import io.kuul.core.testing.FakeTool;
import io.kuul.core.testing.ScriptedProvider;
import io.kuul.core.tool.ArgumentValidator;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.PolicyDecision;
import io.kuul.core.tool.SandboxChecker;
import io.kuul.core.tool.SandboxDecision;
import io.kuul.core.tool.ToolExecutor;
import io.kuul.core.tool.ToolRegistry;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AgentServiceImplTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UserId ALICE = UserId.of("alice");

    @TempDir Path workspace;

    private final InMemorySessionStore sessions = new InMemorySessionStore();
    private ProviderService model = new ScriptedProvider("deepseek");
    private final FakeTool weather = FakeTool.returning("weather", ToolResult.ok("sunny"));

    private final Profile profile =
            new Profile(
                    "default",
                    null,
                    new Profile.ProviderRef("deepseek", null),
                    List.of("weather"),
                    null,
                    null,
                    List.of("cli"),
                    List.of("SOUL.md"),
                    null);

    private AgentServiceImpl service() throws Exception {
        Files.writeString(workspace.resolve("SOUL.md"), "You are kuul.");
        ToolRegistry registry =
                new ToolRegistry() {
                    @Override
                    public Optional<KuulTool> find(String name) {
                        return "weather".equals(name) ? Optional.of(weather) : Optional.empty();
                    }

                    @Override
                    public List<ToolSpec> all() {
                        return List.of(weather.spec());
                    }
                };
        ProviderRegistry providers =
                new ProviderRegistry() {
                    @Override
                    public ProviderService get(String name) {
                        return model;
                    }

                    @Override
                    public Set<String> names() {
                        return Set.of("deepseek");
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
        ToolExecutor executor =
                new ToolExecutor(
                        registry,
                        (p, t) -> PolicyDecision.allow(),
                        ArgumentValidator.acceptAll(),
                        open,
                        new InMemoryToolInvocationRecorder(),
                        new InMemoryAuditSink(),
                        Redaction.none(),
                        new ToolExecutor.Limits(Duration.ofSeconds(5), 10_000));
        return new AgentServiceImpl(
                name ->
                        Map.of("default", profile).entrySet().stream()
                                .filter(e -> e.getKey().equals(name))
                                .map(Map.Entry::getValue)
                                .findFirst(),
                sessions,
                new SessionLocks(),
                new HistoryWindowMemoryService(n -> 20),
                new ContextLoader(workspace),
                new PromptBuilder(registry, (p, t) -> PolicyDecision.allow()),
                new ReActLoop(providers, executor),
                Duration.ofSeconds(10));
    }

    private static AgentRequest ask(String message) {
        return new AgentRequest("default", null, Channel.CLI, ALICE, "alice", message);
    }

    @Test
    void createsASessionThenReusesTheActiveOne() throws Exception {
        ScriptedProvider scripted = new ScriptedProvider("deepseek");
        scripted.thenAnswer("hello").thenAnswer("again");
        model = scripted;
        AgentServiceImpl service = service();

        service.process(ask("hi"));
        service.process(ask("hi again"));

        Session active = sessions.findActive(Channel.CLI, ALICE, "default").orElseThrow();
        assertThat(active.messages())
                .extracting(Message::content)
                .containsExactly("hi", "hello", "hi again", "again");
        // the second turn saw the first one as history
        List<Message> second = scripted.requests().get(1).messages();
        assertThat(second.get(0).role()).isEqualTo(Message.Role.SYSTEM);
        assertThat(second.get(0).content()).startsWith("You are kuul.");
        assertThat(second.subList(1, second.size()))
                .extracting(Message::content)
                .containsExactly("hi", "hello", "hi again");
    }

    @Test
    void fullToolChainIsAppendedToTheSession() throws Exception {
        ScriptedProvider scripted = new ScriptedProvider("deepseek");
        scripted.thenCallTools(ToolCall.of("c1", "weather", JSON.readTree("{}")))
                .thenAnswer("It is sunny.");
        model = scripted;

        AgentResponse r = service().process(ask("weather?"));

        assertThat(r.stopReason()).isEqualTo(AgentResponse.StopReason.FINAL_ANSWER);
        Session s = sessions.findActive(Channel.CLI, ALICE, "default").orElseThrow();
        assertThat(s.messages())
                .extracting(Message::role)
                .containsExactly(
                        Message.Role.USER,
                        Message.Role.ASSISTANT,
                        Message.Role.TOOL,
                        Message.Role.ASSISTANT);
        assertThat(s.messages().get(1).toolCalls()).extracting(ToolCall::id).containsExactly("c1");
        assertThat(s.messages().get(2).toolCallId()).isEqualTo("c1");
    }

    @Test
    void everyTurnGetsAFreshTraceIdVisibleInTheMdcDuringTheRun() throws Exception {
        String[] seen = new String[1];
        model =
                request -> {
                    seen[0] = TraceContext.current().orElse(null);
                    return new ProviderResponse("ok", List.of(), null, "m", 0);
                };

        AgentResponse r = service().process(ask("hi"));

        assertThat(r.traceId()).isNotBlank().isEqualTo(seen[0]);
        assertThat(TraceContext.current()).isEmpty();
    }

    @Test
    void concurrentCallOnTheSameSessionFailsFast() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        model =
                (ProviderRequest request) -> {
                    inside.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return new ProviderResponse("done", List.of(), null, "m", 0);
                };
        AgentServiceImpl service = service();

        CompletableFuture<AgentResponse> first =
                CompletableFuture.supplyAsync(() -> service.process(ask("slow one")));
        assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            assertThatThrownBy(() -> service.process(ask("second")))
                    .isInstanceOf(SessionBusyException.class)
                    .extracting(e -> ((AgentException) e).code())
                    .isEqualTo(AgentException.Code.SESSION_BUSY);
        } finally {
            release.countDown();
        }
        assertThat(first.get(5, TimeUnit.SECONDS).content()).isEqualTo("done");
    }

    @Test
    void unknownProfileIsReported() throws Exception {
        AgentRequest request = new AgentRequest("nope", null, Channel.CLI, ALICE, "alice", "hi");

        assertThatThrownBy(() -> service().process(request))
                .isInstanceOf(AgentException.class)
                .extracting(e -> ((AgentException) e).code())
                .isEqualTo(AgentException.Code.PROFILE_NOT_FOUND);
    }

    @Test
    void profileNotExposedOnTheChannelIsReported() throws Exception {
        AgentRequest request =
                new AgentRequest("default", null, Channel.REST, ALICE, "key-1234", "hi");

        assertThatThrownBy(() -> service().process(request))
                .isInstanceOf(AgentException.class)
                .extracting(e -> ((AgentException) e).code())
                .isEqualTo(AgentException.Code.PROFILE_NOT_FOUND);
    }

    @Test
    void explicitSessionIdMustExistAndBeActive() throws Exception {
        AgentServiceImpl service = service();
        Session archived = sessions.create("default", Channel.CLI, UserId.of("bob"));
        sessions.archive(archived.sessionId());

        assertThatThrownBy(() ->
                        service.process(
                                new AgentRequest(
                                        "default", "missing", Channel.CLI, ALICE, "a", "hi")))
                .extracting(e -> ((AgentException) e).code())
                .isEqualTo(AgentException.Code.SESSION_NOT_FOUND);
        assertThatThrownBy(() ->
                        service.process(
                                new AgentRequest(
                                        "default",
                                        archived.sessionId(),
                                        Channel.CLI,
                                        UserId.of("bob"),
                                        "bob",
                                        "hi")))
                .extracting(e -> ((AgentException) e).code())
                .isEqualTo(AgentException.Code.SESSION_ARCHIVED);
    }

    @Test
    void anotherUsersSessionIsNotFound() throws Exception {
        AgentServiceImpl service = service();
        Session bobs = sessions.create("default", Channel.CLI, UserId.of("bob"));

        assertThatThrownBy(() ->
                        service.process(
                                new AgentRequest(
                                        "default",
                                        bobs.sessionId(),
                                        Channel.CLI,
                                        ALICE,
                                        "alice",
                                        "hi")))
                .extracting(e -> ((AgentException) e).code())
                .isEqualTo(AgentException.Code.SESSION_NOT_FOUND);
    }

    @Test
    void aProfileWithoutChannelsIsCliOnly() {
        Profile unlisted =
                new Profile(
                        "default",
                        null,
                        new Profile.ProviderRef("deepseek", null),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);

        assertThat(unlisted.channels()).containsExactly("cli");
    }
}
