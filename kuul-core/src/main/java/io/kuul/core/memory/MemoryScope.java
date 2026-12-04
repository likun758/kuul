package io.kuul.core.memory;

import io.kuul.core.model.UserId;
import java.util.Objects;

/**
 * Whose memory: one file per (profile, user).
 *
 * @param profile profile name
 * @param user validated end-user id
 */
public record MemoryScope(String profile, UserId user) {

    public MemoryScope {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(user, "user");
    }
}
