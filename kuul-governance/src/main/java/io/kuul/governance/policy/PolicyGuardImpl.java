package io.kuul.governance.policy;

import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.PolicyDecision;
import io.kuul.core.tool.PolicyGuard;
import java.util.Set;

/**
 * Default-deny authorization against the profile's {@code tools} allow-list. An entry is an exact
 * tool name, {@code <ns>.*} (tools named {@code <ns>.<tool>}) or {@code *}. Wildcards only grant
 * LOW-risk tools: a HIGH tool, and the built-in {@code shell} / {@code write_file} / {@code
 * http_post} whatever their declared risk, must be listed by name.
 */
public final class PolicyGuardImpl implements PolicyGuard {

    /** Never granted through a wildcard, even if mislabelled LOW. */
    static final Set<String> ALWAYS_BY_NAME = Set.of("shell", "write_file", "http_post");

    @Override
    public PolicyDecision check(Profile profile, ToolSpec tool) {
        String name = tool.name();
        if (profile.tools().contains(name)) {
            return PolicyDecision.allow();
        }
        boolean wildcard = profile.tools().stream().anyMatch(g -> matches(g, name));
        if (wildcard) {
            if (tool.risk() == ToolSpec.Risk.HIGH || ALWAYS_BY_NAME.contains(name)) {
                return PolicyDecision.deny(
                        "tool '"
                                + name
                                + "' is high risk: profile '"
                                + profile.name()
                                + "' must grant it by name, a wildcard is not enough");
            }
            return PolicyDecision.allow();
        }
        return PolicyDecision.deny(
                "tool '" + name + "' is not granted to profile '" + profile.name() + "'");
    }

    private static boolean matches(String grant, String name) {
        if ("*".equals(grant)) {
            return true;
        }
        if (grant.endsWith(".*")) {
            String prefix = grant.substring(0, grant.length() - 1); // keeps the dot
            return name.startsWith(prefix) && name.length() > prefix.length();
        }
        return false;
    }
}
