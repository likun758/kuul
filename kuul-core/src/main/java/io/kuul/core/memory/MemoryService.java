package io.kuul.core.memory;

import io.kuul.core.model.Session;

/** The engine's only memory entry point. */
public interface MemoryService {

    /**
     * History of the session, already cut to {@code max_history_turns}, plus the long-term memory
     * of the session's (profile, user). Read fresh on every call (no cache).
     */
    MemoryContext context(Session session);
}
