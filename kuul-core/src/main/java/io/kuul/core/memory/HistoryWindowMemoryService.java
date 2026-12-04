package io.kuul.core.memory;

import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * Interim {@link MemoryService} until US-3: the last {@code max_history_turns} turns of the session
 * and no long-term memory. A turn starts at a USER message, so a tool call is never separated from
 * its result. History is cut here and only here.
 */
public final class HistoryWindowMemoryService implements MemoryService {

    private final ToIntFunction<String> maxTurnsByProfile;

    /** {@code maxTurnsByProfile} maps a profile name to its {@code max_history_turns}. */
    public HistoryWindowMemoryService(ToIntFunction<String> maxTurnsByProfile) {
        this.maxTurnsByProfile = maxTurnsByProfile;
    }

    @Override
    public MemoryContext context(Session session) {
        return new MemoryContext(
                window(session.messages(), maxTurnsByProfile.applyAsInt(session.profileName())),
                "");
    }

    /** The messages from the {@code maxTurns}-th last USER message on. */
    public static List<Message> window(List<Message> messages, int maxTurns) {
        int turns = 0;
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i).role() == Message.Role.USER && ++turns == maxTurns) {
                return List.copyOf(messages.subList(i, messages.size()));
            }
        }
        return List.copyOf(messages);
    }
}
