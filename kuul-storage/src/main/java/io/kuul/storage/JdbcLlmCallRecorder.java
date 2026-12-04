package io.kuul.storage;

import io.kuul.core.audit.LlmCall;
import io.kuul.core.audit.LlmCallRecorder;
import java.util.Locale;

/** Writes {@code llm_calls} rows: one per provider call, success or failure. */
public final class JdbcLlmCallRecorder implements LlmCallRecorder {

    private final KuulDatabase db;

    public JdbcLlmCallRecorder(KuulDatabase db) {
        this.db = db;
    }

    @Override
    public void record(LlmCall c) {
        db.writer()
                .write(() ->
                        db.jdbc()
                                .sql(
                                        "insert into llm_calls(call_id, session_id,"
                                                + " trace_id, profile_name, provider,"
                                                + " model, prompt_tokens,"
                                                + " completion_tokens, latency_ms, status,"
                                                + " error, created_at) values (?, ?, ?, ?,"
                                                + " ?, ?, ?, ?, ?, ?, ?, ?)")
                                .params(
                                        c.callId(),
                                        c.sessionId(),
                                        c.traceId(),
                                        c.profileName(),
                                        c.provider(),
                                        c.model(),
                                        c.promptTokens(),
                                        c.completionTokens(),
                                        c.latencyMs(),
                                        c.status().name().toLowerCase(Locale.ROOT),
                                        c.error(),
                                        Times.format(c.createdAt()))
                                .update());
    }
}
