package io.kuul.tool.builtin;

import io.kuul.core.memory.LongTermMemory;
import io.kuul.core.memory.MemoryScope;
import io.kuul.core.memory.RecallMode;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.model.UserId;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.ToolContext;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code save_memory} and {@code recall_memory}: ordinary LOW-risk tools that go through the tool
 * pipeline like any other (FR-016). The memory scope always comes from the call context (profile
 * and user of the session), never from the model's arguments. A thin wrapper: the memory capability
 * itself is {@link LongTermMemory}, implemented in {@code kuul-memory}; every tool lives in {@code
 * kuul-tool} (constitution).
 */
public final class MemoryTools {

    /** Longest entry the model may save. */
    static final int MAX_ENTRY_CHARS = 500;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private MemoryTools() {}

    public static List<KuulTool> all(LongTermMemory memory) {
        return List.of(new Save(memory), new Recall(memory));
    }

    private static MemoryScope scope(ToolContext ctx) {
        return new MemoryScope(ctx.call().profileName(), UserId.of(ctx.call().userId()));
    }

    /** Saves one fact or preference. */
    private record Save(LongTermMemory memory) implements KuulTool {
        private static final ToolSpec SPEC =
                new ToolSpec(
                        "save_memory",
                        "Remember a lasting fact or preference about the user for future"
                                + " conversations (one short sentence).",
                        JSON.readTree(
                                "{\"type\":\"object\",\"additionalProperties\":false,"
                                        + "\"required\":[\"content\"],"
                                        + "\"properties\":{\"content\":{\"type\":\"string\","
                                        + "\"minLength\":1,\"maxLength\":"
                                        + MAX_ENTRY_CHARS
                                        + ",\"description\":\"what to remember\"}}}"),
                        ToolSpec.Risk.LOW,
                        ToolSpec.Source.BUILTIN);

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(JsonNode input, ToolContext ctx) {
            String content = input.path("content").asString("");
            if (content.isBlank()) {
                return ToolResult.failure(ToolResult.Status.INVALID, "content is empty");
            }
            memory.append(scope(ctx), content);
            return ToolResult.ok("saved to memory");
        }
    }

    /** Keyword search in the user's memory. */
    private record Recall(LongTermMemory memory) implements KuulTool {
        private static final ToolSpec SPEC =
                new ToolSpec(
                        "recall_memory",
                        "Search what you remember about the user by keyword (case-insensitive)."
                                + " Returns matching entries with their dates.",
                        JSON.readTree(
                                """
                                {"type":"object","additionalProperties":false,
                                 "required":["query"],
                                 "properties":{"query":{"type":"string","minLength":1,
                                   "description":"keyword to look for"}}}
                                """),
                        ToolSpec.Risk.LOW,
                        ToolSpec.Source.BUILTIN);

        @Override
        public ToolSpec spec() {
            return SPEC;
        }

        @Override
        public ToolResult execute(JsonNode input, ToolContext ctx) {
            List<String> hits =
                    memory.recall(scope(ctx), input.path("query").asString(""), RecallMode.KEYWORD);
            return ToolResult.ok(
                    hits.isEmpty() ? "no memory matches that keyword" : String.join("\n", hits));
        }
    }
}
