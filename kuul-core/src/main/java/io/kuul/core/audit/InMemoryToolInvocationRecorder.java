package io.kuul.core.audit;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Keeps tool call records in memory (until US-5 stores them in SQLite). Thread-safe. */
public final class InMemoryToolInvocationRecorder implements ToolInvocationRecorder {

    private final List<ToolInvocation> invocations = new CopyOnWriteArrayList<>();

    @Override
    public void record(ToolInvocation invocation) {
        invocations.add(invocation);
    }

    public List<ToolInvocation> invocations() {
        return List.copyOf(invocations);
    }
}
