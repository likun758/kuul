package io.kuul.web;

import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;

/** Domain objects as REST JSON (rest-api.md), and stop reasons as HTTP errors. */
public final class WebMapping {

    private WebMapping() {}

    /** An agent answer, or the 503 / 504 error its stop reason calls for. */
    public static Map<String, Object> agentResponse(AgentResponse r) {
        switch (r.stopReason()) {
            case PROVIDER_ERROR ->
                    throw new ApiException(
                            HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_UNAVAILABLE", r.content());
            case DEADLINE_EXCEEDED ->
                    throw new ApiException(
                            HttpStatus.GATEWAY_TIMEOUT, "DEADLINE_EXCEEDED", r.content());
            default -> {
                // FINAL_ANSWER and MAX_ITERATIONS are answers
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("content", r.content());
        out.put("iterations", r.iterations());
        out.put("stopReason", r.stopReason().name());
        out.put("traceId", r.traceId());
        out.put(
                "toolCalls",
                r.toolCalls().stream()
                        .map(c -> Map.of("name", c.name(), "status", status(c.status())))
                        .toList());
        return out;
    }

    static String status(ToolResult.Status s) {
        return switch (s) {
            case OK -> "completed";
            case ERROR -> "failed";
            default -> s.name().toLowerCase(Locale.ROOT);
        };
    }

    public static Map<String, Object> sessionSummary(Session s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", s.sessionId());
        out.put("profile", s.profileName());
        out.put("userId", s.userId().value());
        out.put("status", s.status().name().toLowerCase(Locale.ROOT));
        out.put("createdAt", s.createdAt().toString());
        return out;
    }

    /** Session details with its last {@code max} messages. */
    public static Map<String, Object> sessionDetail(Session s, int max) {
        Map<String, Object> out = sessionSummary(s);
        out.put("lastActiveAt", s.lastActiveAt().toString());
        out.put("archivedAt", s.archivedAt() == null ? null : s.archivedAt().toString());
        List<Message> all = s.messages();
        out.put(
                "messages",
                all.subList(Math.max(0, all.size() - max), all.size()).stream()
                        .map(WebMapping::message)
                        .toList());
        return out;
    }

    static Map<String, Object> message(Message m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", m.role().name().toLowerCase(Locale.ROOT));
        out.put("content", m.content());
        if (!m.toolCalls().isEmpty()) {
            out.put("toolCalls", m.toolCalls().stream().map(WebMapping::toolCall).toList());
        }
        if (m.toolCallId() != null) {
            out.put("toolCallId", m.toolCallId());
        }
        out.put("createdAt", m.createdAt().toString());
        return out;
    }

    private static Map<String, Object> toolCall(ToolCall c) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", c.id());
        out.put("name", c.name());
        out.put("arguments", c.rawArguments());
        return out;
    }
}
