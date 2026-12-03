package io.kuul.core.audit;

import io.kuul.core.model.Session;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * One append-only audit record.
 *
 * @param traceId joins audit, tool_invocations and llm_calls
 * @param timestamp UTC time
 * @param actor CLI: OS user; REST: API key id ({@code key-<sha256 first 8>}), never the key
 * @param userId end user, may be {@code null}
 * @param tenantId always {@code default} in the core phase
 * @param profile profile name, may be {@code null}
 * @param action what happened
 * @param target provider name, tool name or endpoint path
 * @param summary redacted parameter summary (≤ 1KB once written by a sink)
 * @param outcome ok / error / denied / unauthorized / ...
 */
public record AuditEvent(
        String traceId,
        Instant timestamp,
        String actor,
        String userId,
        String tenantId,
        String profile,
        Action action,
        String target,
        String summary,
        String outcome) {

    /** Audited actions; {@link #id()} is the value written to the log. */
    public enum Action {
        LLM_CALL,
        TOOL_CALL,
        POLICY_DENIED,
        API_ACCESS;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public AuditEvent {
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(outcome, "outcome");
        timestamp = timestamp == null ? Instant.now() : timestamp;
        tenantId = tenantId == null ? Session.DEFAULT_TENANT : tenantId;
        summary = summary == null ? "" : summary;
    }
}
