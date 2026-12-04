package io.kuul.core.engine;

import io.kuul.core.CallContext;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.AgentResponse.StopReason;
import io.kuul.core.model.AgentResponse.ToolCallSummary;
import io.kuul.core.model.Message;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import io.kuul.core.provider.ProviderService;
import io.kuul.core.tool.ToolContext;
import io.kuul.core.tool.ToolExecutor;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * kuul's own ReAct loop (constitution III): reason → call tools → observe → repeat, until a final
 * answer, {@code max_iterations}, the deadline, or a provider failure (FR-006, FR-007). Tool calls
 * run in order and only through {@link ToolExecutor}. Never throws.
 */
public final class ReActLoop {

    private static final Logger LOG = LoggerFactory.getLogger(ReActLoop.class);

    /**
     * One run of the loop.
     *
     * @param profile the agent
     * @param prompt system prompt, history and tool definitions
     * @param context trace, session, profile, actor and user for every record
     * @param deadline total time budget of the run ({@code agent.deadline})
     */
    public record Run(Profile profile, AgentPrompt prompt, CallContext context, Duration deadline) {
        public Run {
            Objects.requireNonNull(profile, "profile");
            Objects.requireNonNull(prompt, "prompt");
            Objects.requireNonNull(context, "context");
            Objects.requireNonNull(deadline, "deadline");
        }
    }

    private final ProviderRegistry providers;
    private final ToolExecutor executor;

    public ReActLoop(ProviderRegistry providers, ToolExecutor executor) {
        this.providers = Objects.requireNonNull(providers, "providers");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /**
     * Runs the loop.
     *
     * @param run what to run
     * @param persist receives each batch of new messages (assistant tool calls with their results,
     *     the final answer) as soon as it exists, so the session keeps the full chain
     */
    public AgentResponse run(Run run, Consumer<List<Message>> persist) {
        CallContext ctx = run.context();
        long deadlineAt = System.nanoTime() + run.deadline().toNanos();
        List<Message> messages = new ArrayList<>(run.prompt().messages());
        List<ToolCallSummary> summaries = new ArrayList<>();
        String lastText = null;
        String providerName = run.profile().provider().name();
        int maxIterations = run.profile().settings().maxIterations();
        int iterations = 0;
        try {
            while (iterations < maxIterations) {
                if (System.nanoTime() >= deadlineAt) {
                    return stop(
                            StopReason.DEADLINE_EXCEEDED,
                            iterations,
                            summaries,
                            ctx,
                            lastText,
                            "Stopped: the time limit of " + run.deadline() + " was reached.");
                }
                iterations++;
                ProviderResponse response;
                try {
                    ProviderService provider = providers.get(providerName);
                    response =
                            provider.chat(
                                    new ProviderRequest(
                                            providerName,
                                            messages,
                                            run.prompt().tools(),
                                            run.profile().provider().temperature(),
                                            ctx));
                } catch (RuntimeException e) {
                    LOG.warn("provider {} failed: {}", providerName, e.getClass().getSimpleName());
                    return stop(
                            StopReason.PROVIDER_ERROR,
                            iterations,
                            summaries,
                            ctx,
                            null,
                            "The model provider '"
                                    + providerName
                                    + "' failed (trace "
                                    + ctx.traceId()
                                    + ").");
                }
                if (response.content() != null && !response.content().isBlank()) {
                    lastText = response.content();
                }
                if (response.toolCalls().isEmpty()) {
                    Message answer = Message.assistant(response.content(), List.of());
                    persistQuietly(persist, List.of(answer));
                    return new AgentResponse(
                            response.content() == null ? "" : response.content(),
                            iterations,
                            summaries,
                            ctx.traceId(),
                            StopReason.FINAL_ANSWER);
                }
                if (System.nanoTime() >= deadlineAt) {
                    return stop(
                            StopReason.DEADLINE_EXCEEDED,
                            iterations,
                            summaries,
                            ctx,
                            lastText,
                            "Stopped: the time limit of " + run.deadline() + " was reached.");
                }
                List<Message> batch = new ArrayList<>();
                batch.add(Message.assistant(response.content(), response.toolCalls()));
                ToolContext toolCtx = new ToolContext(run.profile(), ctx);
                for (ToolCall call : response.toolCalls()) {
                    // every call is answered and recorded; past the deadline it is not run
                    Duration left = Duration.ofNanos(Math.max(0, deadlineAt - System.nanoTime()));
                    ToolResult result = executor.execute(call, toolCtx, left);
                    summaries.add(new ToolCallSummary(call.name(), result.status()));
                    batch.add(Message.tool(call.id(), ToolOutputFence.wrap(call.name(), result)));
                }
                messages.addAll(batch);
                persistQuietly(persist, batch);
            }
            return stop(
                    StopReason.MAX_ITERATIONS,
                    iterations,
                    summaries,
                    ctx,
                    lastText,
                    "Stopped after " + iterations + " iterations without a final answer.");
        } catch (RuntimeException e) {
            // last line of defence: nothing escapes the loop
            LOG.error("ReAct loop failed: {}", e.getClass().getSimpleName(), e);
            return stop(
                    StopReason.PROVIDER_ERROR,
                    iterations,
                    summaries,
                    ctx,
                    null,
                    "The agent failed unexpectedly (trace " + ctx.traceId() + ").");
        }
    }

    private static AgentResponse stop(
            StopReason reason,
            int iterations,
            List<ToolCallSummary> summaries,
            CallContext ctx,
            String lastText,
            String notice) {
        LOG.info("ReAct loop stopped: {} after {} iterations", reason, iterations);
        String content = lastText == null ? notice : lastText + "\n\n" + notice;
        return new AgentResponse(content, iterations, summaries, ctx.traceId(), reason);
    }

    private static void persistQuietly(Consumer<List<Message>> persist, List<Message> batch) {
        try {
            persist.accept(batch);
        } catch (RuntimeException e) {
            LOG.error(
                    "could not save messages to the session: {}", e.getClass().getSimpleName(), e);
        }
    }
}
