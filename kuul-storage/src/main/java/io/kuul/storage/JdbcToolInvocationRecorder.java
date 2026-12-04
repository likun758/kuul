package io.kuul.storage;

import io.kuul.core.audit.ToolInvocation;
import io.kuul.core.audit.ToolInvocationRecorder;
import java.util.Locale;

/** Writes {@code tool_invocations} rows (values are already redacted and capped upstream). */
public final class JdbcToolInvocationRecorder implements ToolInvocationRecorder {

    private final KuulDatabase db;

    public JdbcToolInvocationRecorder(KuulDatabase db) {
        this.db = db;
    }

    @Override
    public void record(ToolInvocation i) {
        db.writer()
                .write(() ->
                        db.jdbc()
                                .sql(
                                        "insert into tool_invocations(invocation_id,"
                                                + " session_id, trace_id, profile_name,"
                                                + " tool_name, params_json, status, result,"
                                                + " error, attempts, duration_ms,"
                                                + " created_at) values (?, ?, ?, ?, ?, ?,"
                                                + " ?, ?, ?, ?, ?, ?)")
                                .params(
                                        i.invocationId(),
                                        i.sessionId(),
                                        i.traceId(),
                                        i.profileName() == null ? "" : i.profileName(),
                                        i.toolName(),
                                        i.paramsJson(),
                                        i.status().name().toLowerCase(Locale.ROOT),
                                        i.result(),
                                        i.error(),
                                        i.attempts(),
                                        i.durationMs(),
                                        Times.format(i.createdAt()))
                                .update());
    }
}
