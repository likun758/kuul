package io.kuul.governance.audit;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.audit.AuditEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class JsonlAuditSinkTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant T = Instant.parse("2026-12-04T23:30:00Z");

    @TempDir Path dir;

    private static AuditEvent event(String actor, String summary, Instant at) {
        return new AuditEvent(
                "trace-1",
                at,
                actor,
                "alice",
                null,
                "default",
                AuditEvent.Action.TOOL_CALL,
                "http_get",
                summary,
                "ok");
    }

    private List<JsonNode> lines(String file) throws Exception {
        List<JsonNode> out = new ArrayList<>();
        for (String line : Files.readAllLines(dir.resolve(file), StandardCharsets.UTF_8)) {
            out.add(JSON.readTree(line));
        }
        return out;
    }

    @Test
    void writesOneJsonLinePerEventInTheDailyFile() throws Exception {
        JsonlAuditSink sink = new JsonlAuditSink(dir, new Redactor());

        sink.write(event("alice", "{\"city\":\"Beijing\"}", T));
        sink.write(event("alice", "second", T));

        List<JsonNode> lines = lines("audit-2026-12-04.jsonl");
        assertThat(lines).hasSize(2);
        JsonNode first = lines.get(0);
        assertThat(first.path("trace_id").asString()).isEqualTo("trace-1");
        assertThat(first.path("timestamp").asString()).isEqualTo("2026-12-04T23:30:00Z");
        assertThat(first.path("actor").asString()).isEqualTo("alice");
        assertThat(first.path("user_id").asString()).isEqualTo("alice");
        assertThat(first.path("tenant_id").asString()).isEqualTo("default");
        assertThat(first.path("profile").asString()).isEqualTo("default");
        assertThat(first.path("action").asString()).isEqualTo("tool_call");
        assertThat(first.path("target").asString()).isEqualTo("http_get");
        assertThat(first.path("summary").asString()).isEqualTo("{\"city\":\"Beijing\"}");
        assertThat(first.path("outcome").asString()).isEqualTo("ok");
    }

    @Test
    void theDayIsTheUtcDayOfTheEvent() throws Exception {
        JsonlAuditSink sink = new JsonlAuditSink(dir, new Redactor());

        sink.write(event("alice", "x", Instant.parse("2026-12-05T00:00:01Z")));

        assertThat(dir.resolve("audit-2026-12-05.jsonl")).exists();
    }

    @Test
    void summaryIsRedactedAndAtMostOneKilobyte() throws Exception {
        JsonlAuditSink sink = new JsonlAuditSink(dir, new Redactor());

        sink.write(event("alice", "{\"api_key\":\"k-123\",\"q\":\"x\"}", T));
        sink.write(event("alice", "Authorization: Bearer secret-tok " + "y".repeat(3000), T));

        List<JsonNode> lines = lines("audit-2026-12-04.jsonl");
        assertThat(lines.get(0).path("summary").asString()).doesNotContain("k-123").contains("***");
        String second = lines.get(1).path("summary").asString();
        assertThat(second).doesNotContain("secret-tok");
        assertThat(second.length()).isLessThanOrEqualTo(1024);
    }

    @Test
    void actorNeverCarriesARawKey() throws Exception {
        JsonlAuditSink sink = new JsonlAuditSink(dir, new Redactor());

        sink.write(event("sk-ABCDEFGHIJKLMNOPQRSTUV", "x", T));

        assertThat(lines("audit-2026-12-04.jsonl").get(0).path("actor").asString())
                .doesNotContain("ABCDEFGHIJKLMNOPQRSTUV");
    }

    @Test
    void concurrentWritersNeverInterleaveLines() throws Exception {
        JsonlAuditSink sink = new JsonlAuditSink(dir, new Redactor());
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            String summary = "event-" + i + "-" + "z".repeat(400);
            threads.add(Thread.ofVirtual().start(() -> sink.write(event("alice", summary, T))));
        }
        for (Thread t : threads) {
            t.join();
        }

        assertThat(lines("audit-2026-12-04.jsonl")).hasSize(50);
    }
}
