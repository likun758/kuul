package io.kuul.core.tool;

/**
 * Sandbox check result.
 *
 * @param allowed whether the arguments are inside the sandbox
 * @param reason why not; {@code null} when allowed
 */
public record SandboxDecision(boolean allowed, String reason) {

    private static final SandboxDecision ALLOW = new SandboxDecision(true, null);

    public static SandboxDecision allow() {
        return ALLOW;
    }

    public static SandboxDecision deny(String reason) {
        return new SandboxDecision(false, reason);
    }
}
