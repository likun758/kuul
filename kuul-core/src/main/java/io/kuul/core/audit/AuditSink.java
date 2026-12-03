package io.kuul.core.audit;

/** Append-only audit destination. Implementations redact before writing. */
public interface AuditSink {

    void write(AuditEvent event);
}
