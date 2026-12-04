package io.kuul.core.engine;

import io.kuul.core.model.Message;
import io.kuul.core.model.ToolSpec;
import java.util.List;

/**
 * What one ReAct run starts from.
 *
 * @param messages system prompt followed by the conversation history
 * @param tools definitions of the tools this profile may call
 */
public record AgentPrompt(List<Message> messages, List<ToolSpec> tools) {

    public AgentPrompt {
        messages = List.copyOf(messages);
        tools = List.copyOf(tools);
    }
}
