package io.kuul.storage;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Every SQLite write runs on this one thread (research R4): SQLite allows one writer at a time, and
 * a single queue turns lock contention into ordering. Callers wait for their write.
 */
public final class SqliteWriteExecutor implements AutoCloseable {

    private final ExecutorService executor =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "kuul-sqlite-writer");
                t.setDaemon(true);
                return t;
            });

    /** What a write produced: its value, or the exception it threw. */
    private record Outcome<T>(T value, RuntimeException error) {}

    /** Runs {@code work} on the writer thread and returns its result; its exception is rethrown. */
    public <T> T write(Callable<T> work) {
        Future<Outcome<T>> future =
                executor.submit(() -> {
                    try {
                        return new Outcome<>(work.call(), null);
                    } catch (RuntimeException e) {
                        // e.g. a constraint violation: the caller sees it as thrown
                        return new Outcome<T>(null, e);
                    }
                });
        Outcome<T> outcome;
        try {
            outcome = future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while writing to SQLite", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("SQLite write failed", e);
        }
        if (outcome.error() != null) {
            throw outcome.error();
        }
        return outcome.value();
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
