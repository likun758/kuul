package io.kuul.core.tool;

/**
 * Authorization result.
 *
 * @param allowed whether the call may proceed
 * @param reason why it was denied; {@code null} when allowed
 */
public record PolicyDecision(boolean allowed, String reason) {

    private static final PolicyDecision ALLOW = new PolicyDecision(true, null);

    public static PolicyDecision allow() {
        return ALLOW;
    }

    public static PolicyDecision deny(String reason) {
        return new PolicyDecision(false, reason);
    }
}
