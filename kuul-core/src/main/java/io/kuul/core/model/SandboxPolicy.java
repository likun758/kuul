package io.kuul.core.model;

import java.util.List;

/**
 * Sandbox limits. The global {@code sandbox} in kuul.yaml is the upper bound; a profile's {@code
 * policy} uses the same shape and may only narrow it. A {@code null} section means "not set".
 *
 * @param file file tool limits
 * @param shell shell tool limits
 * @param http HTTP tool limits
 */
public record SandboxPolicy(File file, Shell shell, Http http) {

    /** File limits. */
    public record File(List<String> allowedPaths, Long maxFileBytes) {
        public File {
            allowedPaths = allowedPaths == null ? null : List.copyOf(allowedPaths);
        }
    }

    /** Shell limits. */
    public record Shell(List<String> allowedCommands, Integer timeoutSeconds, Long maxOutputBytes) {
        public Shell {
            allowedCommands = allowedCommands == null ? null : List.copyOf(allowedCommands);
        }
    }

    /** HTTP limits. */
    public record Http(List<String> allowedDomains, Long maxResponseBytes, Integer maxRedirects) {
        public Http {
            allowedDomains = allowedDomains == null ? null : List.copyOf(allowedDomains);
        }
    }

    public static SandboxPolicy none() {
        return new SandboxPolicy(null, null, null);
    }
}
