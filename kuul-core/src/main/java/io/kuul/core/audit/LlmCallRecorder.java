package io.kuul.core.audit;

/** Persists {@link LlmCall}s. In memory until US-5, then SQLite. */
public interface LlmCallRecorder {

    void record(LlmCall call);
}
