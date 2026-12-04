package io.kuul.core.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A conversation. At most one ACTIVE session exists per (channel, user, profile).
 *
 * @param sessionId UUID
 * @param tenantId always {@link #DEFAULT_TENANT} in the core phase (extension point)
 * @param profileName profile the session runs on
 * @param channel cli or rest
 * @param userId end user
 * @param status active or archived
 * @param messages full message sequence including tool calls and results
 * @param createdAt creation time
 * @param lastActiveAt last message time
 * @param archivedAt archive time, {@code null} while active
 */
public record Session(
        String sessionId,
        String tenantId,
        String profileName,
        Channel channel,
        UserId userId,
        Status status,
        List<Message> messages,
        Instant createdAt,
        Instant lastActiveAt,
        Instant archivedAt) {

    public static final String DEFAULT_TENANT = "default";

    /** Session lifecycle: ACTIVE → ARCHIVED (idle timeout or explicit delete). */
    public enum Status {
        ACTIVE,
        ARCHIVED
    }

    public Session {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(profileName, "profileName");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(status, "status");
        tenantId = tenantId == null ? DEFAULT_TENANT : tenantId;
        messages = messages == null ? List.of() : List.copyOf(messages);
    }
}
