package io.kuul.core.memory;

import java.util.List;

/** Long-term memory, one MEMORY.md per (profile, user). */
public interface LongTermMemory {

    void append(MemoryScope scope, String entry);

    String load(MemoryScope scope);

    /** Core phase supports {@link RecallMode#KEYWORD} only. */
    List<String> recall(MemoryScope scope, String query, RecallMode mode);

    void truncateIfNeeded(MemoryScope scope);
}
