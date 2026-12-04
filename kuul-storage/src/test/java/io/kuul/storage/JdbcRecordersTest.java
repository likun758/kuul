package io.kuul.storage;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.audit.LlmCall;
import io.kuul.core.audit.ToolInvocation;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JdbcRecordersTest {

    @TempDir Path dir;

    @Test
    void rowsLandAndAreQueryableBySessionAndTrace() {
        try (KuulDatabase db = KuulDatabase.open(dir.resolve("kuul.db"))) {
            new JdbcToolInvocationRecorder(db)
                    .record(
                            new ToolInvocation(
                                    "inv-1",
                                    "s-1",
                                    "trace-1",
                                    "default",
                                    "http_get",
                                    "{\"url\":\"https://x\"}",
                                    ToolInvocation.Status.COMPLETED,
                                    "HTTP 200",
                                    null,
                                    2,
                                    15,
                                    Instant.parse("2026-12-04T00:00:00Z")));
            new JdbcToolInvocationRecorder(db)
                    .record(
                            new ToolInvocation(
                                    "inv-2",
                                    null,
                                    "trace-1",
                                    "default",
                                    "write_file",
                                    "{}",
                                    ToolInvocation.Status.DENIED,
                                    null,
                                    "not granted",
                                    0,
                                    1,
                                    null));
            new JdbcLlmCallRecorder(db)
                    .record(
                            new LlmCall(
                                    "call-1",
                                    "s-1",
                                    "trace-1",
                                    "default",
                                    "deepseek",
                                    "deepseek-chat",
                                    null,
                                    null,
                                    42,
                                    LlmCall.Status.ERROR,
                                    "503",
                                    null));

            Map<String, Object> inv =
                    db.jdbc()
                            .sql("select * from tool_invocations where invocation_id = 'inv-1'")
                            .query()
                            .singleRow();
            assertThat(inv)
                    .containsEntry("session_id", "s-1")
                    .containsEntry("trace_id", "trace-1")
                    .containsEntry("status", "completed")
                    .containsEntry("params_json", "{\"url\":\"https://x\"}")
                    .containsEntry("attempts", 2)
                    .containsEntry("created_at", "2026-12-04T00:00:00.000000000Z");
            assertThat(
                            db.jdbc()
                                    .sql(
                                            "select status from tool_invocations where trace_id = ?"
                                                    + " order by invocation_id")
                                    .param("trace-1")
                                    .query(String.class)
                                    .list())
                    .containsExactly("completed", "denied");
            Map<String, Object> call =
                    db.jdbc()
                            .sql("select * from llm_calls where session_id = 's-1'")
                            .query()
                            .singleRow();
            assertThat(call)
                    .containsEntry("provider", "deepseek")
                    .containsEntry("status", "error")
                    .containsEntry("error", "503")
                    .containsEntry("prompt_tokens", null)
                    .containsEntry("completion_tokens", null);
        }
    }
}
