package io.kuul.storage;

import io.kuul.core.session.SessionStore;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Archives sessions idle for longer than {@code session.idle_timeout}, once a minute. */
public final class SessionArchiver implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SessionArchiver.class);

    private final SessionStore sessions;
    private final Duration idleTimeout;
    private final Clock clock;
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "kuul-session-archiver");
                t.setDaemon(true);
                return t;
            });

    public SessionArchiver(SessionStore sessions, Duration idleTimeout, Clock clock) {
        this.sessions = sessions;
        this.idleTimeout = idleTimeout;
        this.clock = clock;
    }

    /** Starts the schedule (every {@code period}). */
    public SessionArchiver start(Duration period) {
        scheduler.scheduleWithFixedDelay(
                this::runOnce, period.toMillis(), period.toMillis(), TimeUnit.MILLISECONDS);
        return this;
    }

    /** One pass; returns how many sessions were archived. Never throws. */
    public int runOnce() {
        try {
            int n = sessions.archiveIdleBefore(clock.instant().minus(idleTimeout));
            if (n > 0) {
                LOG.info("archived {} idle sessions", n);
            }
            return n;
        } catch (RuntimeException e) {
            LOG.warn("archiving idle sessions failed: {}", e.getClass().getSimpleName());
            return 0;
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
