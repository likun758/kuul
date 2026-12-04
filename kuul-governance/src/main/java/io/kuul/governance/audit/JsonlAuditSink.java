package io.kuul.governance.audit;

import io.kuul.core.audit.AuditEvent;
import io.kuul.core.audit.AuditSink;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.locks.ReentrantLock;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Append-only audit stream: one JSON line per event in {@code logs/audit/audit-YYYY-MM-DD.jsonl}
 * (UTC day of the event). Every event passes the {@link Redactor} first; the summary is at most
 * 1KB. Each write opens, appends and closes the file, so every event is on disk when {@link #write}
 * returns.
 */
public final class JsonlAuditSink implements AuditSink {

    static final int MAX_SUMMARY = 1024;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private final Path dir;
    private final Redactor redactor;
    private final ReentrantLock lock = new ReentrantLock();

    public JsonlAuditSink(Path dir, Redactor redactor) {
        this.dir = dir;
        this.redactor = redactor;
    }

    @Override
    public void write(AuditEvent event) {
        ObjectNode line = JSON.createObjectNode();
        line.put("trace_id", event.traceId());
        line.put("timestamp", DateTimeFormatter.ISO_INSTANT.format(event.timestamp()));
        line.put("actor", redactor.redact(event.actor()));
        line.put("user_id", event.userId());
        line.put("tenant_id", event.tenantId());
        line.put("profile", event.profile());
        line.put("action", event.action().id());
        line.put("target", event.target());
        line.put("summary", summary(event.summary()));
        line.put("outcome", event.outcome());
        Path file = dir.resolve("audit-" + DAY.format(event.timestamp()) + ".jsonl");
        String text = JSON.writeValueAsString(line) + "\n";
        lock.lock();
        try {
            Files.createDirectories(dir);
            Files.writeString(
                    file,
                    text,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                    StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new UncheckedIOException("could not write audit event to " + file, e);
        } finally {
            lock.unlock();
        }
    }

    private String summary(String summary) {
        String redacted = redactSummary(summary);
        if (redacted.length() <= MAX_SUMMARY) {
            return redacted;
        }
        return redacted.substring(0, MAX_SUMMARY - Redactor.TRUNCATED.length())
                + Redactor.TRUNCATED;
    }

    /** JSON summaries are redacted by key; anything else as free text. */
    private String redactSummary(String summary) {
        String trimmed = summary.strip();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                JsonNode node = JSON.readTree(trimmed);
                return redactor.redact(redactor.redact(node).toString());
            } catch (JacksonException e) {
                // not JSON after all: redact as text
                return redactor.redact(summary);
            }
        }
        return redactor.redact(summary);
    }
}
