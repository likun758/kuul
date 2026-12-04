package io.kuul.core.tool;

import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolSpec;

/** Step b of the tool pipeline: is this profile allowed to call this tool? Default deny. */
public interface PolicyGuard {

    PolicyDecision check(Profile profile, ToolSpec tool);
}
