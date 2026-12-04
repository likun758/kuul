package io.kuul.boot;

import java.nio.file.Path;
import java.util.Objects;

/**
 * The kuul workspace directory (default {@code .kuul/}).
 *
 * @param root workspace root
 */
public record Workspace(Path root) {

    public Workspace {
        root = Objects.requireNonNull(root, "root").toAbsolutePath().normalize();
    }

    public Path kuulYaml() {
        return root.resolve("kuul.yaml");
    }

    /** Where the daily audit JSONL files go. */
    public Path auditDir() {
        return root.resolve("logs").resolve("audit");
    }

    /**
     * The project directory: the parent of the workspace. Relative sandbox paths and file tool
     * paths resolve against it.
     */
    public Path projectDir() {
        Path parent = root.getParent();
        return parent == null ? root : parent;
    }
}
