package io.kuul.core.session;

import io.kuul.core.model.Channel;
import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import io.kuul.core.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Session persistence. In memory until US-5, then SQLite. */
public interface SessionStore {

    Session create(String profile, Channel channel, UserId userId);

    Optional<Session> find(String sessionId);

    Optional<Session> findActive(Channel channel, UserId userId, String profile);

    /** Appends messages and saves them immediately. */
    void append(String sessionId, List<Message> messages);

    void archive(String sessionId);

    /** Archives active sessions idle since before {@code cutoff}; returns how many. */
    int archiveIdleBefore(Instant cutoff);
}
