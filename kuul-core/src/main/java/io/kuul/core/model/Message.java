package io.kuul.core.model;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * One entry of the conversation sent to the model.
 *
 * @param role who produced the message
 * @param content text; may be {@code null} for an assistant message that only calls tools
 * @param toolCalls tool calls requested by the model; only on {@link Role#ASSISTANT}
 * @param toolCallId the {@link ToolCall#id()} this result answers; required on {@link Role#TOOL}
 * @param createdAt creation time
 */
public record Message(
        Role role, String content, List<ToolCall> toolCalls, String toolCallId, Instant createdAt) {

    /** Largest accepted user message, in UTF-8 bytes (spec edge case: 32KB). */
    public static final int MAX_USER_CONTENT_BYTES = 32 * 1024;

    /** Message author. */
    public enum Role {
        SYSTEM,
        USER,
        ASSISTANT,
        TOOL
    }

    public Message {
        Objects.requireNonNull(role, "role");
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        createdAt = createdAt == null ? Instant.now() : createdAt;
        if (role == Role.TOOL && (toolCallId == null || toolCallId.isBlank())) {
            throw new IllegalArgumentException("a TOOL message needs a toolCallId");
        }
        if (role != Role.ASSISTANT && !toolCalls.isEmpty()) {
            throw new IllegalArgumentException("only ASSISTANT messages carry tool calls");
        }
        if (role == Role.USER
                && content != null
                && content.getBytes(StandardCharsets.UTF_8).length > MAX_USER_CONTENT_BYTES) {
            throw new IllegalArgumentException(
                    "user message exceeds " + MAX_USER_CONTENT_BYTES + " bytes");
        }
    }

    public static Message system(String content) {
        return new Message(Role.SYSTEM, content, List.of(), null, null);
    }

    public static Message user(String content) {
        return new Message(Role.USER, content, List.of(), null, null);
    }

    public static Message assistant(String content, List<ToolCall> toolCalls) {
        return new Message(Role.ASSISTANT, content, toolCalls, null, null);
    }

    public static Message tool(String toolCallId, String content) {
        return new Message(Role.TOOL, content, List.of(), toolCallId, null);
    }
}
