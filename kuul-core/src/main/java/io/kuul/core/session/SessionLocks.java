package io.kuul.core.session;

import io.kuul.core.agent.SessionBusyException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One lock per session: a second message for a session that is still being processed fails fast
 * with {@link SessionBusyException} instead of queueing. {@link ReentrantLock}, not {@code
 * synchronized}, so virtual threads are never pinned.
 */
public final class SessionLocks {

    /** Releases the session lock. */
    public interface Lease extends AutoCloseable {
        @Override
        void close();
    }

    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    /** Takes the lock or throws {@link SessionBusyException} at once. */
    public Lease acquire(String sessionId) {
        ReentrantLock lock = locks.computeIfAbsent(sessionId, id -> new ReentrantLock());
        if (!lock.tryLock()) {
            throw new SessionBusyException(sessionId);
        }
        return lock::unlock;
    }
}
