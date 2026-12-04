package io.kuul.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KuulDatabaseTest {

    @TempDir Path dir;

    @Test
    void migratesAFreshFileWithWalAndBusyTimeout() {
        Path file = dir.resolve("data/kuul.db");
        try (KuulDatabase db = KuulDatabase.open(file)) {
            assertThat(file).isRegularFile();
            assertThat(db.jdbc().sql("PRAGMA journal_mode").query(String.class).single())
                    .isEqualToIgnoringCase("wal");
            assertThat(db.jdbc().sql("PRAGMA busy_timeout").query(Integer.class).single())
                    .isEqualTo(5000);
            List<String> tables =
                    db.jdbc()
                            .sql(
                                    "select name from sqlite_master where type = 'table' order by name")
                            .query(String.class)
                            .list();
            assertThat(tables).contains("sessions", "tool_invocations", "llm_calls");
        }
    }

    @Test
    void migrationIsIdempotent() {
        Path file = dir.resolve("kuul.db");
        try (KuulDatabase first = KuulDatabase.open(file)) {
            first.writer()
                    .write(() ->
                            first.jdbc()
                                    .sql(
                                            "insert into llm_calls(call_id, trace_id, provider,"
                                                    + " model, latency_ms, status, created_at)"
                                                    + " values ('c', 't', 'p', 'm', 1, 'ok', 'now')")
                                    .update());
        }
        try (KuulDatabase again = KuulDatabase.open(file)) {
            assertThat(
                            again.jdbc()
                                    .sql("select count(*) from llm_calls")
                                    .query(Integer.class)
                                    .single())
                    .isEqualTo(1);
        }
    }
}
