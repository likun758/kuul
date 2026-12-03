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
}
