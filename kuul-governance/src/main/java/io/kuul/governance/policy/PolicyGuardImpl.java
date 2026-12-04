package io.kuul.governance.policy;

import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.PolicyDecision;
import io.kuul.core.tool.PolicyGuard;

/**
 * Default-deny authorization: a tool runs only when the profile's {@code tools} list names it
 * exactly. Wildcard grants ({@code *}, {@code <ns>.*}, LOW risk only) arrive in US-4; until then a
 * wildcard grants nothing.
 */
public final class PolicyGuardImpl implements PolicyGuard {

    @Override
    public PolicyDecision check(Profile profile, ToolSpec tool) {
        if (profile.tools().contains(tool.name())) {
            return PolicyDecision.allow();
        }
        return PolicyDecision.deny(
                "tool '" + tool.name() + "' is not granted to profile '" + profile.name() + "'");
    }
}
