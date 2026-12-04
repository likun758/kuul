package io.kuul.core;

import java.util.Objects;

/**
 * Who and what a model or tool call belongs to; copied into every call record and audit event.
 *
 * @param traceId trace id of the request
 * @param sessionId session, or {@code null} for calls outside a session
 * @param profileName profile, or {@code null} outside an agent run
 * @param actor operator (CLI: OS user; REST: API key id, never the key)
 * @param userId end user, or {@code null}
 */
public record CallContext(
        String traceId, String sessionId, String profileName, String actor, String userId) {

    public CallContext {
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(actor, "actor");
    }
}
