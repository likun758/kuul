package io.kuul.tool.builtin;

import io.kuul.core.CallContext;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.audit.Redaction;
import io.kuul.core.model.Profile;
import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.tool.ArgumentValidator;
import io.kuul.core.tool.PolicyDecision;
import io.kuul.core.tool.ToolContext;
import io.kuul.core.tool.ToolExecutor;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.tool.sandbox.SandboxCheckerImpl;
import java.time.Duration;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/** Runs built-in tools through the real {@link ToolExecutor} with the real sandbox checker. */
final class PipelineFixture {

    static final JsonMapper JSON = JsonMapper.builder().build();

    final InMemoryToolInvocationRecorder invocations = new InMemoryToolInvocationRecorder();
    final InMemoryAuditSink audit = new InMemoryAuditSink();
    private final ToolExecutor executor;

    PipelineFixture(ToolRegistryImpl registry, SandboxPolicy global, java.nio.file.Path base) {
        executor =
                new ToolExecutor(
                        registry,
                        (p, t) -> PolicyDecision.allow(),
                        ArgumentValidator.acceptAll(),
                        new SandboxCheckerImpl(global, base),
                        invocations,
                        audit,
                        Redaction.none(),
                        new ToolExecutor.Limits(Duration.ofSeconds(10), 64 * 1024),
                        d -> {});
    }

    static Profile profile(SandboxPolicy policy, List<String> tools) {
        return new Profile(
                "default",
                null,
                new Profile.ProviderRef("p", null),
                tools,
                null,
                policy,
                null,
                null,
                null);
    }

    ToolResult run(Profile profile, String tool, String argsJson) {
        return executor.execute(
                ToolCall.of("c1", tool, JSON.readTree(argsJson)),
                new ToolContext(profile, new CallContext("t", "s", "default", "a", "a")));
    }
}
