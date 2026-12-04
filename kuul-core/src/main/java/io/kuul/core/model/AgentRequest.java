package io.kuul.core.model;

import java.util.Objects;

/**
 * One user turn sent to an agent; the shared entry point of CLI and REST.
 *
 * @param profile profile name
 * @param sessionId existing session, or {@code null} for the active / a new one
 * @param channel where the request comes from
 * @param userId end user (CLI: OS user; REST: caller's userId or the API key id)
 * @param actor operator for audit (CLI: OS user; REST: API key id, never the key)
 * @param message user message
 */
public record AgentRequest(
        String profile,
        String sessionId,
        Channel channel,
        UserId userId,
        String actor,
        String message) {

    public AgentRequest {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(message, "message");
    }
}
