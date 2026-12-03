package io.kuul.core.tool;

import io.kuul.core.CallContext;
import io.kuul.core.model.Profile;
import java.util.Objects;

/**
 * What a tool call runs under.
 *
 * @param profile the calling agent's profile (grants and sandbox policy)
 * @param call trace / session / actor for records and audit
 */
public record ToolContext(Profile profile, CallContext call) {

    public ToolContext {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(call, "call");
    }
}
