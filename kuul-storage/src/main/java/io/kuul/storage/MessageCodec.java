package io.kuul.storage;

import io.kuul.core.model.Message;
import io.kuul.core.model.ToolCall;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** {@code sessions.messages_json}: the full message sequence, tool calls and results included. */
final class MessageCodec {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private MessageCodec() {}

    static String write(List<Message> messages) {
        ArrayNode out = JSON.createArrayNode();
        for (Message m : messages) {
            ObjectNode n = out.addObject();
            n.put("role", m.role().name());
            n.put("content", m.content());
            n.put("toolCallId", m.toolCallId());
            n.put("createdAt", m.createdAt().toString());
            ArrayNode calls = n.putArray("toolCalls");
            for (ToolCall c : m.toolCalls()) {
                calls.addObject()
                        .put("id", c.id())
                        .put("name", c.name())
                        .put("arguments", c.rawArguments())
                        .put("malformed", c.malformed());
            }
        }
        return out.toString();
    }

    static List<Message> read(String json) {
        List<Message> out = new ArrayList<>();
        for (JsonNode n : JSON.readTree(json).values()) {
            List<ToolCall> calls = new ArrayList<>();
            for (JsonNode c : n.path("toolCalls").values()) {
                String raw = c.path("arguments").asString(null);
                calls.add(
                        c.path("malformed").asBoolean(false)
                                ? ToolCall.malformed(
                                        c.path("id").asString(), c.path("name").asString(), raw)
                                : new ToolCall(
                                        c.path("id").asString(),
                                        c.path("name").asString(),
                                        JSON.readTree(raw),
                                        raw,
                                        false));
            }
            out.add(
                    new Message(
                            Message.Role.valueOf(n.path("role").asString()),
                            text(n.path("content")),
                            calls,
                            text(n.path("toolCallId")),
                            Instant.parse(n.path("createdAt").asString())));
        }
        return out;
    }

    private static String text(JsonNode node) {
        return node.isNull() || node.isMissingNode() ? null : node.asString();
    }
}
