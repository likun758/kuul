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

    /** SQLite database: sessions and call records. */
    public Path databaseFile() {
        return root.resolve("data").resolve("kuul.db");
    }

    public Path mcpServersYaml() {
        return root.resolve("mcp_servers.yaml");
    }

    /** Java plugin JARs with {@code @Tool} classes. */
    public Path pluginsDir() {
        return root.resolve("plugins");
    }

    /** Long-term memory: {@code memory/<profile>/<user>/MEMORY.md}. */
    public Path memoryDir() {
        return root.resolve("memory");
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
