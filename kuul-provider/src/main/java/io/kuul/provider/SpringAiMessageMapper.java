package io.kuul.provider;

import io.kuul.core.model.Message;
import io.kuul.core.model.ToolCall;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Converts between kuul's domain messages and Spring AI's. Spring AI types never leave this module.
 */
final class SpringAiMessageMapper {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FUNCTION = "function";

    private SpringAiMessageMapper() {}

    static List<org.springframework.ai.chat.messages.Message> toSpringAi(List<Message> messages) {
        Map<String, String> toolNames = new HashMap<>();
        List<org.springframework.ai.chat.messages.Message> out = new ArrayList<>(messages.size());
        for (Message m : messages) {
            switch (m.role()) {
                case SYSTEM -> out.add(new SystemMessage(m.content()));
                case USER -> out.add(new UserMessage(m.content()));
                case ASSISTANT -> {
                    List<AssistantMessage.ToolCall> calls = new ArrayList<>();
                    for (ToolCall c : m.toolCalls()) {
                        String wire = ToolNames.encode(c.name());
                        toolNames.put(c.id(), wire);
                        calls.add(
                                new AssistantMessage.ToolCall(
                                        c.id(), FUNCTION, wire, c.rawArguments()));
                    }
                    out.add(
                            AssistantMessage.builder()
                                    .content(m.content())
                                    .toolCalls(calls)
                                    .build());
                }
                case TOOL ->
                        out.add(
                                ToolResponseMessage.builder()
                                        .responses(
                                                List.of(
                                                        new ToolResponseMessage.ToolResponse(
                                                                m.toolCallId(),
                                                                toolNames.getOrDefault(
                                                                        m.toolCallId(), ""),
                                                                m.content() == null
                                                                        ? ""
                                                                        : m.content())))
                                        .build());
            }
        }
        return out;
    }

    /** The model's tool calls, with wire names decoded back to kuul names. */
    static List<ToolCall> toolCalls(AssistantMessage output, Map<String, String> decoder) {
        List<ToolCall> out = new ArrayList<>();
        for (AssistantMessage.ToolCall c : output.getToolCalls()) {
            String name = c.name() == null ? null : decoder.getOrDefault(c.name(), c.name());
            out.add(parse(c.id(), name, c.arguments()));
        }
        return out;
    }

    /** Keeps the raw text and marks the call malformed when the arguments are not a JSON object. */
    static ToolCall parse(String id, String name, String arguments) {
        String raw = arguments == null ? "" : arguments;
        try {
            JsonNode node = JSON.readTree(raw.isBlank() ? "{}" : raw);
            if (node == null || !node.isObject()) {
                return ToolCall.malformed(id, name, raw);
            }
            return new ToolCall(id, name, node, raw, false);
        } catch (JacksonException e) {
            return ToolCall.malformed(id, name, raw);
        }
    }
}
