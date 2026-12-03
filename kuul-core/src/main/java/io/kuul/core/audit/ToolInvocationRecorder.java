package io.kuul.core.audit;

/** Persists {@link ToolInvocation}s. In memory until US-5, then SQLite. */
public interface ToolInvocationRecorder {

    void record(ToolInvocation invocation);
}
