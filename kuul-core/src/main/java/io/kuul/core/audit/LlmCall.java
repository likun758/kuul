package io.kuul.core.audit;

import java.time.Instant;
import java.util.Objects;

/**
 * Record of one model call (llm_calls), written on success and on failure.
 *
 * @param callId id
 * @param sessionId session, may be {@code null}
 * @param traceId trace id
 * @param profileName profile, may be {@code null}
 * @param provider provider name
 * @param model model name
 * @param promptTokens may be {@code null} when the provider did not report usage
 * @param completionTokens may be {@code null}
 * @param latencyMs round-trip time
 * @param status ok or error
 * @param error error message, {@code null} on success
 * @param createdAt time
 */
public record LlmCall(
        String callId,
        String sessionId,
        String traceId,
        String profileName,
        String provider,
        String model,
        Integer promptTokens,
        Integer completionTokens,
        long latencyMs,
        Status status,
        String error,
        Instant createdAt) {

    /** Call outcome. */
    public enum Status {
        OK,
        ERROR
    }

    public LlmCall {
        Objects.requireNonNull(callId, "callId");
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(status, "status");
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }
}
