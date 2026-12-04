package io.kuul.tool.sandbox;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Path rules shared by the sandbox checker and the file tools, so both see the same file. Relative
 * paths (in tool arguments and in {@code allowed_paths}) are resolved against the project
 * directory: the parent of the workspace ({@code .kuul/}).
 */
public final class SandboxPaths {

    private SandboxPaths() {}

    /**
     * Where shell commands run: the first allowed root (the profile's, when it narrows the file
     * sandbox, else the global one). Empty when no file sandbox is configured: then no shell.
     */
    public static java.util.Optional<Path> shellWorkDir(
            io.kuul.core.model.SandboxPolicy global,
            io.kuul.core.model.Profile profile,
            Path base) {
        java.util.List<String> roots =
                profile.policy().file() != null && profile.policy().file().allowedPaths() != null
                        ? profile.policy().file().allowedPaths()
                        : global.file() == null ? null : global.file().allowedPaths();
        if (roots == null || roots.isEmpty()) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(resolve(base, roots.get(0)));
    }

    /** The absolute, normalized path a tool argument refers to. */
    public static Path resolve(Path base, String path) {
        return base.toAbsolutePath().resolve(path).normalize();
    }

    /**
     * The real path with every symlink resolved, for paths that may not exist yet: the deepest
     * existing ancestor goes through {@link Path#toRealPath}, the rest is appended. A dangling
     * symlink fails with {@link IOException}, so it can never be written through.
     */
    public static Path real(Path absolute) throws IOException {
        Path existing = absolute;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }
        if (existing == null) {
            return absolute;
        }
        return existing.toRealPath().resolve(existing.relativize(absolute)).normalize();
    }
}
