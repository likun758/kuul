package io.kuul.core.tool;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.CallContext;
import io.kuul.core.audit.AuditEvent;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.audit.Redaction;
import io.kuul.core.audit.ToolInvocation;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.testing.FakeTool;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ToolExecutorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Map<String, KuulTool> tools = new LinkedHashMap<>();
    private final InMemoryToolInvocationRecorder recorder = new InMemoryToolInvocationRecorder();
    private final InMemoryAuditSink audit = new InMemoryAuditSink();
    private final List<Duration> sleeps = new ArrayList<>();

    private PolicyGuard policy = (profile, tool) -> PolicyDecision.allow();
    private ArgumentValidator validator = ArgumentValidator.acceptAll();
    private SandboxChecker sandbox = allowAllSandbox();
    private Redaction redaction = Redaction.none();
    private Duration toolTimeout = Duration.ofSeconds(5);

    private final ToolRegistry registry =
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

    private ToolExecutor executor() {
        return new ToolExecutor(
                registry,
                policy,
                validator,
                sandbox,
                recorder,
                audit,
                redaction,
                new ToolExecutor.Limits(toolTimeout, 1000),
                sleeps::add);
    }

    private static ToolContext ctx() {
        return new ToolContext(
                new Profile(
                        "default",
                        null,
                        new Profile.ProviderRef("p", null),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null),
                new CallContext("trace-1", "session-1", "default", "alice", "alice"));
    }

    private static ToolCall call(String name, String json) {
        return ToolCall.of("call-1", name, JSON.readTree(json));
    }

    private void assertOneRecordAndOneAuditEvent() {
        assertThat(recorder.invocations()).hasSize(1);
        assertThat(audit.events()).hasSize(1);
        ToolInvocation inv = recorder.invocations().get(0);
        AuditEvent event = audit.events().get(0);
        assertThat(inv.traceId()).isEqualTo("trace-1");
        assertThat(inv.sessionId()).isEqualTo("session-1");
        assertThat(event.traceId()).isEqualTo("trace-1");
        assertThat(event.actor()).isEqualTo("alice");
        assertThat(event.profile()).isEqualTo("default");
    }

    @Test
    void successRunsTheToolAndRecordsIt() {
        FakeTool weather = FakeTool.returning("weather", ToolResult.ok("sunny"));
        tools.put("weather", weather);

        ToolResult result = executor().execute(call("weather", "{\"city\":\"Beijing\"}"), ctx());

        assertThat(result).isEqualTo(ToolResult.ok("sunny"));
        assertThat(weather.inputs()).hasSize(1);
        assertOneRecordAndOneAuditEvent();
        ToolInvocation inv = recorder.invocations().get(0);
        assertThat(inv.status()).isEqualTo(ToolInvocation.Status.COMPLETED);
        assertThat(inv.toolName()).isEqualTo("weather");
        assertThat(inv.paramsJson()).isEqualTo("{\"city\":\"Beijing\"}");
        assertThat(inv.attempts()).isEqualTo(1);
        AuditEvent event = audit.events().get(0);
        assertThat(event.action()).isEqualTo(AuditEvent.Action.TOOL_CALL);
        assertThat(event.target()).isEqualTo("weather");
        assertThat(event.outcome()).isEqualTo("ok");
    }

    @Test
    void unknownToolIsNotFound() {
        ToolResult result = executor().execute(call("nope", "{}"), ctx());

        assertThat(result.status()).isEqualTo(ToolResult.Status.NOT_FOUND);
        assertThat(result.error()).contains("nope");
        assertOneRecordAndOneAuditEvent();
        assertThat(recorder.invocations().get(0).status())
                .isEqualTo(ToolInvocation.Status.NOT_FOUND);
    }

    @Test
    void policyDenialNeverRunsTheTool() {
        FakeTool writer = FakeTool.returning("write_file", ToolResult.ok("written"));
        tools.put("write_file", writer);
        policy = (profile, tool) -> PolicyDecision.deny("write_file is not granted");

        ToolResult result = executor().execute(call("write_file", "{}"), ctx());

        assertThat(result.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(result.error()).isEqualTo("write_file is not granted");
        assertThat(writer.inputs()).isEmpty();
        assertOneRecordAndOneAuditEvent();
        assertThat(recorder.invocations().get(0).status()).isEqualTo(ToolInvocation.Status.DENIED);
        AuditEvent event = audit.events().get(0);
        assertThat(event.action()).isEqualTo(AuditEvent.Action.POLICY_DENIED);
        assertThat(event.outcome()).isEqualTo("denied");
    }

    @Test
    void sandboxDenialNeverRunsTheTool() {
        FakeTool http = FakeTool.returning("http_get", ToolResult.ok("page"));
        tools.put("http_get", http);
        sandbox =
                new SandboxChecker() {
                    @Override
                    public SandboxDecision check(Profile profile, ToolSpec tool, JsonNode input) {
                        return SandboxDecision.deny("host evil.example is not allowed");
                    }

                    @Override
                    public SandboxDecision checkRedirect(
                            Profile profile, ToolSpec tool, java.net.URI target) {
                        return SandboxDecision.deny("no");
                    }
                };

        ToolResult result = executor().execute(call("http_get", "{}"), ctx());

        assertThat(result.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(result.error()).contains("evil.example");
        assertThat(http.inputs()).isEmpty();
        assertOneRecordAndOneAuditEvent();
        assertThat(audit.events().get(0).action()).isEqualTo(AuditEvent.Action.POLICY_DENIED);
    }

    @Test
    void schemaViolationIsInvalidAndNeverRunsTheTool() {
        FakeTool weather = FakeTool.returning("weather", ToolResult.ok("sunny"));
        tools.put("weather", weather);
        validator = (schema, args) -> List.of("/city: required property missing");

        ToolResult result = executor().execute(call("weather", "{}"), ctx());

        assertThat(result.status()).isEqualTo(ToolResult.Status.INVALID);
        assertThat(result.error()).contains("/city");
        assertThat(weather.inputs()).isEmpty();
        assertOneRecordAndOneAuditEvent();
        assertThat(recorder.invocations().get(0).status()).isEqualTo(ToolInvocation.Status.INVALID);
    }

    @Test
    void malformedArgumentsAreInvalid() {
        FakeTool weather = FakeTool.returning("weather", ToolResult.ok("sunny"));
        tools.put("weather", weather);

        ToolResult result =
                executor().execute(ToolCall.malformed("call-1", "weather", "{city:"), ctx());

        assertThat(result.status()).isEqualTo(ToolResult.Status.INVALID);
        assertThat(result.error()).contains("not a JSON object");
        assertThat(weather.inputs()).isEmpty();
        assertOneRecordAndOneAuditEvent();
        assertThat(recorder.invocations().get(0).paramsJson()).isEqualTo("{city:");
    }

    @Test
    void toolExceptionBecomesAnErrorResult() {
        tools.put("boom", FakeTool.throwing("boom", new IllegalStateException("disk on fire")));

        ToolResult result = executor().execute(call("boom", "{}"), ctx());

        assertThat(result.status()).isEqualTo(ToolResult.Status.ERROR);
        assertThat(result.error()).contains("disk on fire");
        assertThat(sleeps).isEmpty();
        assertOneRecordAndOneAuditEvent();
        assertThat(recorder.invocations().get(0).status()).isEqualTo(ToolInvocation.Status.FAILED);
        assertThat(audit.events().get(0).outcome()).isEqualTo("error");
    }

    @Test
    void retryableErrorIsRetriedWithExponentialBackoffAtMostThreeTimes() {
        AtomicInteger attempts = new AtomicInteger();
        tools.put(
                "flaky",
                FakeTool.of(
                        FakeTool.spec("flaky", ToolSpec.Risk.LOW),
                        in -> {
                            attempts.incrementAndGet();
                            return ToolResult.error("503 from upstream", true);
                        }));

        ToolResult result = executor().execute(call("flaky", "{}"), ctx());

        assertThat(attempts).hasValue(4); // 1 try + 3 retries
        assertThat(sleeps)
                .containsExactly(
                        Duration.ofMillis(200), Duration.ofMillis(400), Duration.ofMillis(800));
        assertThat(result.status()).isEqualTo(ToolResult.Status.ERROR);
        assertThat(result.error()).contains("503 from upstream");
        assertOneRecordAndOneAuditEvent();
        assertThat(recorder.invocations().get(0).attempts()).isEqualTo(4);
    }

    @Test
    void retryStopsAtTheFirstSuccess() {
        AtomicInteger attempts = new AtomicInteger();
        tools.put(
                "flaky",
                FakeTool.of(
                        FakeTool.spec("flaky", ToolSpec.Risk.LOW),
                        in ->
                                attempts.incrementAndGet() < 2
                                        ? ToolResult.error("busy", true)
                                        : ToolResult.ok("done")));

        ToolResult result = executor().execute(call("flaky", "{}"), ctx());

        assertThat(result).isEqualTo(ToolResult.ok("done"));
        assertThat(sleeps).containsExactly(Duration.ofMillis(200));
        assertThat(recorder.invocations().get(0).attempts()).isEqualTo(2);
    }

    @Test
    void toolRunningPastTheTimeoutIsStopped() {
        toolTimeout = Duration.ofMillis(100);
        tools.put(
                "slow",
                FakeTool.returning("slow", ToolResult.ok("late")).withDelay(Duration.ofSeconds(5)));

        long start = System.nanoTime();
        ToolResult result = executor().execute(call("slow", "{}"), ctx());
        long tookMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(result.status()).isEqualTo(ToolResult.Status.TIMEOUT);
        assertThat(tookMs).isLessThan(2000);
        assertOneRecordAndOneAuditEvent();
        assertThat(recorder.invocations().get(0).status()).isEqualTo(ToolInvocation.Status.TIMEOUT);
    }

    @Test
    void longOutputIsTruncatedToTheLimit() {
        tools.put("big", FakeTool.returning("big", ToolResult.ok("x".repeat(5000))));

        ToolResult result = executor().execute(call("big", "{}"), ctx());

        assertThat(result.content()).hasSizeLessThanOrEqualTo(1000).endsWith("…(truncated)");
    }

    @Test
    void nullResultFromAToolIsAnError() {
        tools.put("null", FakeTool.of(FakeTool.spec("null", ToolSpec.Risk.LOW), in -> null));

        ToolResult result = executor().execute(call("null", "{}"), ctx());

        assertThat(result.status()).isEqualTo(ToolResult.Status.ERROR);
        assertOneRecordAndOneAuditEvent();
    }

    @Test
    void parametersAreRedactedBeforeTheyAreRecorded() {
        tools.put("login", FakeTool.returning("login", ToolResult.ok("ok")));
        redaction =
                new Redaction() {
                    @Override
                    public JsonNode redact(JsonNode node) {
                        ObjectNode copy = (ObjectNode) node.deepCopy();
                        copy.put("password", "***");
                        return copy;
                    }

                    @Override
                    public String redact(String text) {
                        return text.replace("hunter2", "***");
                    }
                };

        executor().execute(call("login", "{\"password\":\"hunter2\"}"), ctx());

        assertThat(recorder.invocations().get(0).paramsJson()).doesNotContain("hunter2");
        assertThat(audit.events().get(0).summary()).doesNotContain("hunter2");
    }

    @Test
    void aFailingRecorderStillWritesTheAuditEventAndNeverThrows() {
        tools.put("weather", FakeTool.returning("weather", ToolResult.ok("sunny")));
        ToolExecutor broken =
                new ToolExecutor(
                        registry,
                        policy,
                        validator,
                        sandbox,
                        inv -> {
                            throw new IllegalStateException("db down");
                        },
                        audit,
                        redaction,
                        new ToolExecutor.Limits(toolTimeout, 1000),
                        sleeps::add);

        ToolResult result = broken.execute(call("weather", "{}"), ctx());

        assertThat(result).isEqualTo(ToolResult.ok("sunny"));
        assertThat(audit.events()).hasSize(1);
    }

    private static SandboxChecker allowAllSandbox() {
        return new SandboxChecker() {
            @Override
            public SandboxDecision check(Profile profile, ToolSpec tool, JsonNode input) {
                return SandboxDecision.allow();
            }

            @Override
            public SandboxDecision checkRedirect(
                    Profile profile, ToolSpec tool, java.net.URI target) {
                return SandboxDecision.allow();
            }
        };
    }

    @Test
    void anAttemptNeverOutlivesTheAgentDeadline() {
        tools.put(
                "slow",
                FakeTool.returning("slow", ToolResult.ok("late")).withDelay(Duration.ofSeconds(5)));

        long start = System.nanoTime();
        ToolResult result = executor().execute(call("slow", "{}"), ctx(), Duration.ofMillis(100));
        long tookMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(result.status()).isEqualTo(ToolResult.Status.TIMEOUT);
        assertThat(tookMs).isLessThan(2000);
    }

    @Test
    void withNoTimeLeftTheToolDoesNotRunButIsStillRecorded() {
        FakeTool weather = FakeTool.returning("weather", ToolResult.ok("sunny"));
        tools.put("weather", weather);

        ToolResult result = executor().execute(call("weather", "{}"), ctx(), Duration.ZERO);

        assertThat(result.status()).isEqualTo(ToolResult.Status.TIMEOUT);
        assertThat(result.error()).contains("deadline");
        assertThat(weather.inputs()).isEmpty();
        assertOneRecordAndOneAuditEvent();
    }

    @Test
    void noRetryStartsPastTheDeadline() {
        AtomicInteger attempts = new AtomicInteger();
        tools.put(
                "flaky",
                FakeTool.of(
                        FakeTool.spec("flaky", ToolSpec.Risk.LOW),
                        in -> {
                            attempts.incrementAndGet();
                            return ToolResult.error("busy", true);
                        }));

        executor().execute(call("flaky", "{}"), ctx(), Duration.ofMillis(300));

        // 200 ms backoff fits once; 400 ms would pass the deadline
        assertThat(attempts.get()).isLessThanOrEqualTo(2);
        assertThat(sleeps).doesNotContain(Duration.ofMillis(400));
    }

    @Test
    void secretsInsideStringValuesAreMaskedInTheRecordToo() {
        tools.put("http", FakeTool.returning("http", ToolResult.ok("ok")));
        redaction =
                new Redaction() {
                    @Override
                    public JsonNode redact(JsonNode node) {
                        return node;
                    }

                    @Override
                    public String redact(String text) {
                        return text.replace("SECRET", "***");
                    }
                };

        executor().execute(call("http", "{\"url\":\"https://h/?api_key=SECRET\"}"), ctx());

        assertThat(recorder.invocations().get(0).paramsJson()).doesNotContain("SECRET");
    }

    @Test
    void storedResultAndErrorAreCutToFourKilobytes() {
        tools.put("big", FakeTool.returning("big", ToolResult.ok("x".repeat(9000))));
        tools.put("bad", FakeTool.returning("bad", ToolResult.error("e".repeat(9000), false)));
        ToolExecutor big =
                new ToolExecutor(
                        registry,
                        policy,
                        validator,
                        sandbox,
                        recorder,
                        audit,
                        redaction,
                        new ToolExecutor.Limits(toolTimeout, 64 * 1024),
                        sleeps::add);

        big.execute(call("big", "{}"), ctx());
        big.execute(call("bad", "{}"), ctx());

        assertThat(recorder.invocations().get(0).result()).hasSizeLessThanOrEqualTo(4096);
        assertThat(recorder.invocations().get(1).error()).hasSizeLessThanOrEqualTo(4096);
    }
}
