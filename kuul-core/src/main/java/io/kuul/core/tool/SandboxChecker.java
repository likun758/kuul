package io.kuul.core.tool;

import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolSpec;
import java.net.URI;
import tools.jackson.databind.JsonNode;

/** Step c of the tool pipeline: are these arguments inside the sandbox? */
public interface SandboxChecker {

    SandboxDecision check(Profile profile, ToolSpec tool, JsonNode input);

    /** Called by HTTP tools for every redirect hop; same host rules as {@link #check}. */
    SandboxDecision checkRedirect(Profile profile, ToolSpec tool, URI target);
}
