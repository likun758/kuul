package io.kuul.memory;

import io.kuul.core.memory.HistoryWindowMemoryService;
import io.kuul.core.memory.LongTermMemory;
import io.kuul.core.memory.MemoryContext;
import io.kuul.core.memory.MemoryScope;
import io.kuul.core.memory.MemoryService;
import io.kuul.core.model.Session;
import java.util.function.ToIntFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The engine's only view of memory: the session's last {@code max_history_turns} turns plus the
 * long-term memory of the session's (profile, user), read fresh on every call.
 */
public final class MemoryServiceImpl implements MemoryService {

    private static final Logger LOG = LoggerFactory.getLogger(MemoryServiceImpl.class);

    private final LongTermMemory memory;
    private final ToIntFunction<String> maxTurnsByProfile;

    public MemoryServiceImpl(LongTermMemory memory, ToIntFunction<String> maxTurnsByProfile) {
        this.memory = memory;
        this.maxTurnsByProfile = maxTurnsByProfile;
    }

    @Override
    public MemoryContext context(Session session) {
        return new MemoryContext(
                HistoryWindowMemoryService.window(
                        session.messages(), maxTurnsByProfile.applyAsInt(session.profileName())),
                longTerm(session));
    }

    /** An unreadable memory file must not make the agent unusable: answer without it. */
    private String longTerm(Session session) {
        try {
            return memory.load(new MemoryScope(session.profileName(), session.userId()));
        } catch (RuntimeException e) {
            LOG.warn(
                    "long-term memory of profile {} could not be read: {}",
                    session.profileName(),
                    e.getClass().getSimpleName());
            return "";
        }
    }
}
