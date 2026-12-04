package io.kuul.core.session;

import io.kuul.core.agent.AgentException;
import io.kuul.core.model.Channel;
import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import io.kuul.core.model.UserId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Session store kept in memory until US-5 stores sessions in SQLite. Enforces the same rule as the
 * table's partial unique index: at most one ACTIVE CLI session per (user, profile); REST sessions
 * are addressed by id and may be several.
 */
public final class InMemorySessionStore implements SessionStore {

    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Session> sessions = new LinkedHashMap<>();

    @Override
    public Session create(String profile, Channel channel, UserId userId) {
        lock.lock();
        try {
            if (channel == Channel.CLI && findActiveLocked(channel, userId, profile).isPresent()) {
                throw new IllegalStateException(
                        "an active session already exists for "
                                + channel.id()
                                + "/"
                                + userId
                                + "/"
                                + profile);
            }
            Instant now = Instant.now();
            Session s =
                    new Session(
                            UUID.randomUUID().toString(),
                            Session.DEFAULT_TENANT,
                            profile,
                            channel,
                            userId,
                            Session.Status.ACTIVE,
                            List.of(),
                            now,
                            now,
                            null);
            sessions.put(s.sessionId(), s);
            return s;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<Session> find(String sessionId) {
        lock.lock();
        try {
            return Optional.ofNullable(sessions.get(sessionId));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<Session> findActive(Channel channel, UserId userId, String profile) {
        lock.lock();
        try {
            return findActiveLocked(channel, userId, profile);
        } finally {
            lock.unlock();
        }
    }

    private Optional<Session> findActiveLocked(Channel channel, UserId userId, String profile) {
        return sessions.values().stream()
                .filter(s -> s.status() == Session.Status.ACTIVE)
                .filter(s -> s.channel() == channel)
                .filter(s -> s.userId().equals(userId))
                .filter(s -> s.profileName().equals(profile))
                .findFirst();
    }

    @Override
    public void append(String sessionId, List<Message> messages) {
        lock.lock();
        try {
            Session s = sessions.get(sessionId);
            if (s == null) {
                throw new IllegalStateException("no session " + sessionId);
            }
            if (s.status() != Session.Status.ACTIVE) {
                throw new AgentException(
                        AgentException.Code.SESSION_ARCHIVED,
                        "session " + sessionId + " is archived");
            }
            List<Message> all = new ArrayList<>(s.messages());
            all.addAll(messages);
            sessions.put(
                    sessionId,
                    new Session(
                            s.sessionId(),
                            s.tenantId(),
                            s.profileName(),
                            s.channel(),
                            s.userId(),
                            s.status(),
                            all,
                            s.createdAt(),
                            Instant.now(),
                            null));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void archive(String sessionId) {
        lock.lock();
        try {
            Session s = sessions.get(sessionId);
            if (s != null && s.status() == Session.Status.ACTIVE) {
                sessions.put(sessionId, archived(s));
            }
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int archiveIdleBefore(Instant cutoff) {
        lock.lock();
        try {
            int n = 0;
            for (Session s : List.copyOf(sessions.values())) {
                if (s.status() == Session.Status.ACTIVE && s.lastActiveAt().isBefore(cutoff)) {
                    sessions.put(s.sessionId(), archived(s));
                    n++;
                }
            }
            return n;
        } finally {
            lock.unlock();
        }
    }

    private static Session archived(Session s) {
        return new Session(
                s.sessionId(),
                s.tenantId(),
                s.profileName(),
                s.channel(),
                s.userId(),
                Session.Status.ARCHIVED,
                s.messages(),
                s.createdAt(),
                s.lastActiveAt(),
                Instant.now());
    }
}
