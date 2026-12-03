package io.kuul.core.memory;

import io.kuul.core.model.Message;
import java.util.List;

/**
 * What the prompt builder gets from memory.
 *
 * @param history truncated conversation history
 * @param longTermMemory MEMORY.md text (already limited), empty if none
 */
public record MemoryContext(List<Message> history, String longTermMemory) {

    public MemoryContext {
        history = history == null ? List.of() : List.copyOf(history);
        longTermMemory = longTermMemory == null ? "" : longTermMemory;
    }
}
