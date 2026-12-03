package io.kuul.core.audit;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Keeps call records in memory (until US-5 stores them in SQLite). Thread-safe. */
public final class InMemoryLlmCallRecorder implements LlmCallRecorder {

    private final List<LlmCall> calls = new CopyOnWriteArrayList<>();

    @Override
    public void record(LlmCall call) {
        calls.add(call);
    }

    public List<LlmCall> calls() {
        return List.copyOf(calls);
    }
}
