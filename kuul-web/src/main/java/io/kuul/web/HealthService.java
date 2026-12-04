package io.kuul.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/**
 * {@code GET /health}: the database and each provider, UP or DOWN. Checks run at most every 30
 * seconds; between runs the cached result is returned.
 */
public final class HealthService {

    static final Duration CACHE = Duration.ofSeconds(30);

    /**
     * One health result.
     *
     * @param up every check is UP
     * @param database database status
     * @param providers provider name → status
     */
    public record Health(boolean up, String database, Map<String, String> providers) {
        public Health {
            providers = Map.copyOf(providers);
        }
    }

    private final BooleanSupplier database;
    private final Map<String, BooleanSupplier> providers;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();
    private Health cached;
    private Instant cachedAt = Instant.MIN;

    public HealthService(
            BooleanSupplier database, Map<String, BooleanSupplier> providers, Clock clock) {
        this.database = database;
        this.providers = Map.copyOf(providers);
        this.clock = clock;
    }

    public Health check() {
        lock.lock();
        try {
            Instant now = clock.instant();
            if (cached == null || now.isAfter(cachedAt.plus(CACHE))) {
                cached = run();
                cachedAt = now;
            }
            return cached;
        } finally {
            lock.unlock();
        }
    }

    private Health run() {
        boolean dbUp = safe(database);
        Map<String, String> p = new LinkedHashMap<>();
        boolean all = dbUp;
        for (Map.Entry<String, BooleanSupplier> e : new java.util.TreeMap<>(providers).entrySet()) {
            boolean up = safe(e.getValue());
            all &= up;
            p.put(e.getKey(), up ? "UP" : "DOWN");
        }
        return new Health(all, dbUp ? "UP" : "DOWN", p);
    }

    private static boolean safe(BooleanSupplier check) {
        try {
            return check.getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
