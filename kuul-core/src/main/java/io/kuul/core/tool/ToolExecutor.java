package io.kuul.core.tool;

import io.kuul.core.CallContext;
import io.kuul.core.audit.AuditEvent;
import io.kuul.core.audit.AuditSink;
import io.kuul.core.audit.Redaction;
import io.kuul.core.audit.ToolInvocation;
import io.kuul.core.audit.ToolInvocationRecorder;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * The only way a tool runs (constitution V). Six steps, research R8: <b>a</b> find → <b>b</b>
 * authorize ({@link PolicyGuard}, default deny) → <b>c</b> validate (JSON Schema + {@link
 * SandboxChecker}) → <b>d</b> execute (timeout, output limit, retry with backoff) → <b>e</b> record
 * (one {@link ToolInvocation} and one {@link AuditEvent}) → <b>f</b> return the result. A failure
 * in a–d skips straight to e; e and f run for every call. Never throws.
 */
public final class ToolExecutor {

    /** Retries after the first attempt, for results marked retryable (FR-010). */
    static final int MAX_RETRIES = 3;

    /** First backoff; doubles on each retry (200 ms × 2ⁿ). */
    static final Duration BASE_BACKOFF = Duration.ofMillis(200);

    private static final Logger LOG = LoggerFactory.getLogger(ToolExecutor.class);
    private static final String TRUNCATED = "…(truncated)";
    private static final int MAX_SUMMARY_CHARS = 1024;
    private static final int MAX_RECORD_CHARS = 4096;

    /**
     * Limits applied to every tool.
     *
     * @param toolTimeout one attempt's time limit ({@code agent.tool_timeout})
     * @param maxOutputChars output longer than this is cut, marked {@code …(truncated)}
     */
    public record Limits(Duration toolTimeout, int maxOutputChars) {
        public static final int DEFAULT_MAX_OUTPUT_CHARS = 64 * 1024;

        public Limits {
            Objects.requireNonNull(toolTimeout, "toolTimeout");
            if (maxOutputChars <= TRUNCATED.length()) {
                throw new IllegalArgumentException("maxOutputChars too small");
            }
        }
    }

    /** Waits between retries; replaced in tests. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final ToolRegistry registry;
    private final PolicyGuard policy;
    private final ArgumentValidator validator;
    private final SandboxChecker sandbox;
    private final ToolInvocationRecorder recorder;
    private final AuditSink audit;
    private final Redaction redaction;
    private final Limits limits;
    private final Sleeper sleeper;

    public ToolExecutor(
            ToolRegistry registry,
            PolicyGuard policy,
            ArgumentValidator validator,
            SandboxChecker sandbox,
            ToolInvocationRecorder recorder,
            AuditSink audit,
            Redaction redaction,
            Limits limits) {
        this(
                registry,
                policy,
                validator,
                sandbox,
                recorder,
                audit,
                redaction,
                limits,
                Thread::sleep);
    }

    public ToolExecutor(
            ToolRegistry registry,
            PolicyGuard policy,
            ArgumentValidator validator,
            SandboxChecker sandbox,
            ToolInvocationRecorder recorder,
            AuditSink audit,
            Redaction redaction,
            Limits limits,
            Sleeper sleeper) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.sandbox = Objects.requireNonNull(sandbox, "sandbox");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.redaction = Objects.requireNonNull(redaction, "redaction");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    /** Runs one tool call through the pipeline with no time budget beyond the tool timeout. */
    public ToolResult execute(ToolCall call, ToolContext ctx) {
        return execute(call, ctx, null);
    }

    /**
     * Runs one tool call through the pipeline. Never throws.
     *
     * @param budget time left until the agent deadline, or {@code null} for none: each attempt gets
     *     at most this much, no retry starts past it, and with nothing left the tool does not run
     *     (TIMEOUT, still recorded)
     */
    public ToolResult execute(ToolCall call, ToolContext ctx, Duration budget) {
        long start = System.nanoTime();
        long endNanos = budget == null ? Long.MAX_VALUE : start + budget.toNanos();
        Outcome outcome;
        try {
            outcome = run(call, ctx, endNanos);
        } catch (RuntimeException e) {
            // defensive: a broken port must not escape the pipeline
            outcome = new Outcome(ToolResult.error(describe(e), false), 0, false);
        }
        long durationMs = (System.nanoTime() - start) / 1_000_000;
        record(call, ctx, outcome, durationMs);
        return outcome.result();
    }

    /** Steps a–d. */
    private Outcome run(ToolCall call, ToolContext ctx, long endNanos) {
        // a. find
        Optional<KuulTool> found = registry.find(call.name());
        if (found.isEmpty()) {
            return new Outcome(
                    ToolResult.failure(
                            ToolResult.Status.NOT_FOUND, "no tool named '" + call.name() + "'"),
                    0,
                    false);
        }
        KuulTool tool = found.get();
        ToolSpec spec = tool.spec();

        // b. authorize (default deny)
        PolicyDecision decision = policy.check(ctx.profile(), spec);
        if (decision == null || !decision.allowed()) {
            String reason =
                    decision == null || decision.reason() == null
                            ? "tool '" + spec.name() + "' is not granted"
                            : decision.reason();
            return new Outcome(ToolResult.failure(ToolResult.Status.DENIED, reason), 0, true);
        }

        // c. validate: arguments, then sandbox
        if (call.malformed() || !call.arguments().isObject()) {
            return new Outcome(
                    ToolResult.failure(
                            ToolResult.Status.INVALID, "arguments are not a JSON object"),
                    0,
                    false);
        }
        List<String> violations = validator.validate(spec.inputSchema(), call.arguments());
        if (!violations.isEmpty()) {
            return new Outcome(
                    ToolResult.failure(
                            ToolResult.Status.INVALID,
                            "invalid arguments: " + String.join("; ", violations)),
                    0,
                    false);
        }
        SandboxDecision sandboxed = sandbox.check(ctx.profile(), spec, call.arguments());
        if (sandboxed == null || !sandboxed.allowed()) {
            String reason =
                    sandboxed == null || sandboxed.reason() == null
                            ? "blocked by the sandbox"
                            : sandboxed.reason();
            return new Outcome(ToolResult.failure(ToolResult.Status.DENIED, reason), 0, true);
        }

        // d. execute, retrying retryable errors with exponential backoff, within the deadline
        if (remaining(endNanos).isZero()) {
            return new Outcome(
                    ToolResult.failure(
                            ToolResult.Status.TIMEOUT,
                            "the agent deadline was reached; tool '" + call.name() + "' not run"),
                    0,
                    false);
        }
        int attempts = 0;
        ToolResult result;
        while (true) {
            attempts++;
            Duration timeout = min(limits.toolTimeout(), remaining(endNanos));
            result = attemptOnce(tool, call, ctx, timeout);
            if (result.status() != ToolResult.Status.ERROR
                    || !result.retryable()
                    || attempts > MAX_RETRIES) {
                break;
            }
            Duration backoff = BASE_BACKOFF.multipliedBy(1L << (attempts - 1));
            if (backoff.compareTo(remaining(endNanos)) >= 0) {
                break; // a retry could not finish before the deadline
            }
            try {
                sleeper.sleep(backoff);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return new Outcome(truncate(result), attempts, false);
    }

    /** One attempt on a virtual thread, bounded by the tool timeout; exceptions become results. */
    private ToolResult attemptOnce(
            KuulTool tool, ToolCall call, ToolContext ctx, Duration timeout) {
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        FutureTask<ToolResult> task =
                new FutureTask<>(() -> {
                    if (mdc != null) {
                        MDC.setContextMap(mdc);
                    }
                    try {
                        return tool.execute(call.arguments(), ctx);
                    } finally {
                        MDC.clear();
                    }
                });
        Thread.ofVirtual().name("kuul-tool-" + call.name()).start(task);
        try {
            // nanoseconds, never rounded down: a budget-limited attempt must not return before
            // the agent deadline, or the loop would call the model once more past it
            ToolResult result = task.get(Math.max(1, timeout.toNanos()), TimeUnit.NANOSECONDS);
            return result == null
                    ? ToolResult.error("tool '" + call.name() + "' returned no result", false)
                    : result;
        } catch (TimeoutException e) {
            task.cancel(true);
            return ToolResult.failure(
                    ToolResult.Status.TIMEOUT,
                    "tool '" + call.name() + "' timed out after " + timeout);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return ToolResult.error(describe(cause), false);
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            return ToolResult.error("interrupted", false);
        }
    }

    private static Duration remaining(long endNanos) {
        if (endNanos == Long.MAX_VALUE) {
            return NoDeadline.VALUE;
        }
        long left = endNanos - System.nanoTime();
        return left <= 0 ? Duration.ZERO : Duration.ofNanos(left);
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    /** "No deadline": far beyond any tool timeout. */
    private static final class NoDeadline {
        static final Duration VALUE = Duration.ofDays(365);

        private NoDeadline() {}
    }

    private ToolResult truncate(ToolResult result) {
        String content = result.content();
        int max = limits.maxOutputChars();
        if (content.length() <= max) {
            return result;
        }
        return new ToolResult(
                result.status(),
                content.substring(0, max - TRUNCATED.length()) + TRUNCATED,
                result.error(),
                result.retryable());
    }

    /** Step e: exactly one call record and one audit event, whatever happened. */
    private void record(ToolCall call, ToolContext ctx, Outcome outcome, long durationMs) {
        CallContext c = ctx.call();
        ToolResult result = outcome.result();
        String params = params(call);
        String error = result.error() == null ? null : cap(redaction.redact(result.error()));
        LOG.info(
                "tool call {} → {} in {} ms (attempts {})",
                call.name(),
                result.status(),
                durationMs,
                outcome.attempts());
        try {
            recorder.record(
                    new ToolInvocation(
                            UUID.randomUUID().toString(),
                            c.sessionId(),
                            c.traceId(),
                            c.profileName(),
                            call.name(),
                            params,
                            invocationStatus(result.status()),
                            result.status() == ToolResult.Status.OK
                                    ? cap(redaction.redact(result.content()))
                                    : null,
                            error,
                            outcome.attempts(),
                            durationMs,
                            Instant.now()));
        } catch (RuntimeException e) {
            LOG.error("could not record tool call {}: {}", call.name(), describe(e));
        }
        try {
            audit.write(
                    new AuditEvent(
                            c.traceId(),
                            Instant.now(),
                            c.actor(),
                            c.userId(),
                            null,
                            c.profileName(),
                            outcome.denied() || result.status() == ToolResult.Status.DENIED
                                    ? AuditEvent.Action.POLICY_DENIED
                                    : AuditEvent.Action.TOOL_CALL,
                            call.name(),
                            summary(params, error),
                            result.status() == ToolResult.Status.OK
                                    ? "ok"
                                    : result.status().name().toLowerCase(Locale.ROOT)));
        } catch (RuntimeException e) {
            LOG.error("could not audit tool call {}: {}", call.name(), describe(e));
        }
    }

    /** Key-based masking, then free-text patterns (e.g. {@code ?api_key=} inside a URL). */
    private String params(ToolCall call) {
        if (call.malformed() || call.arguments() == null) {
            return cap(redaction.redact(String.valueOf(call.rawArguments())));
        }
        return cap(redaction.redact(redaction.redact(call.arguments()).toString()));
    }

    /** Stored result / error / params are cut to 4KB (data-model.md {@code tool_invocations}). */
    private static String cap(String s) {
        return s.length() <= MAX_RECORD_CHARS
                ? s
                : s.substring(0, MAX_RECORD_CHARS - TRUNCATED.length()) + TRUNCATED;
    }

    private static String summary(String params, String error) {
        String s = error == null ? params : params + " → " + error;
        return s.length() <= MAX_SUMMARY_CHARS
                ? s
                : s.substring(0, MAX_SUMMARY_CHARS - TRUNCATED.length()) + TRUNCATED;
    }

    private static ToolInvocation.Status invocationStatus(ToolResult.Status status) {
        return switch (status) {
            case OK -> ToolInvocation.Status.COMPLETED;
            case ERROR -> ToolInvocation.Status.FAILED;
            case TIMEOUT -> ToolInvocation.Status.TIMEOUT;
            case DENIED -> ToolInvocation.Status.DENIED;
            case NOT_FOUND -> ToolInvocation.Status.NOT_FOUND;
            case INVALID -> ToolInvocation.Status.INVALID;
        };
    }

    private static String describe(Throwable e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    /**
     * What steps a–d produced.
     *
     * @param result the tool result
     * @param attempts how many times the tool ran (0 if it never ran)
     * @param denied true when the policy or the sandbox refused the call
     */
    private record Outcome(ToolResult result, int attempts, boolean denied) {}
}
