package io.kuul.core.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class MessageTest {

    @Test
    void toolMessageNeedsToolCallId() {
        assertThatThrownBy(() -> new Message(Message.Role.TOOL, "x", List.of(), null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("toolCallId");
        assertThat(Message.tool("call-1", "ok").toolCallId()).isEqualTo("call-1");
    }

    @Test
    void onlyAssistantCarriesToolCalls() {
        ToolCall call =
                ToolCall.of("c1", "http_get", JsonMapper.builder().build().createObjectNode());
        assertThat(Message.assistant(null, List.of(call)).toolCalls()).containsExactly(call);
        assertThatThrownBy(() -> new Message(Message.Role.USER, "hi", List.of(call), null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void userMessageIsLimitedTo32KiB() {
        assertThat(Message.user("a".repeat(Message.MAX_USER_CONTENT_BYTES)).content())
                .hasSize(Message.MAX_USER_CONTENT_BYTES);
        assertThatThrownBy(() -> Message.user("a".repeat(Message.MAX_USER_CONTENT_BYTES + 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void malformedToolCallKeepsRawArguments() {
        ToolCall call = ToolCall.malformed("c2", "write_file", "{not json");
        assertThat(call.malformed()).isTrue();
        assertThat(call.rawArguments()).isEqualTo("{not json");
        assertThat(call.arguments()).isNull();
    }

    @Test
    void createdAtDefaultsToNow() {
        assertThat(Message.user("hi").createdAt()).isNotNull();
    }
}
