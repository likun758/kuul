package io.kuul.core.testing;

import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.ToolContext;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Configurable test tool: fixed result, exception or delay; records each input it receives. */
public final class FakeTool implements KuulTool {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ToolSpec spec;
    private final Function<JsonNode, ToolResult> behavior;
    private final Duration delay;
    private final List<JsonNode> inputs = new CopyOnWriteArrayList<>();

    private FakeTool(ToolSpec spec, Function<JsonNode, ToolResult> behavior, Duration delay) {
        this.spec = spec;
        this.behavior = behavior;
        this.delay = delay;
    }

    public static ToolSpec spec(String name, ToolSpec.Risk risk) {
        return new ToolSpec(
                name,
                "fake " + name,
                JSON.readTree("{\"type\":\"object\"}"),
                risk,
                ToolSpec.Source.BUILTIN);
    }

    public static FakeTool returning(String name, ToolResult result) {
        return new FakeTool(spec(name, ToolSpec.Risk.LOW), in -> result, Duration.ZERO);
    }

    public static FakeTool throwing(String name, RuntimeException error) {
        return new FakeTool(
                spec(name, ToolSpec.Risk.LOW),
                in -> {
                    throw error;
                },
                Duration.ZERO);
    }

    public static FakeTool of(ToolSpec spec, Function<JsonNode, ToolResult> behavior) {
        return new FakeTool(spec, behavior, Duration.ZERO);
    }

    public FakeTool withDelay(Duration newDelay) {
        return new FakeTool(spec, behavior, newDelay);
    }

    @Override
    public ToolSpec spec() {
        return spec;
    }

    @Override
    public ToolResult execute(JsonNode input, ToolContext ctx) {
        inputs.add(input);
        if (!delay.isZero()) {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ToolResult.error("interrupted", false);
            }
        }
        return behavior.apply(input);
    }

    public List<JsonNode> inputs() {
        return List.copyOf(inputs);
    }
}
