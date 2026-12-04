package io.kuul.tool.builtin;

import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.tool.KuulRisk;
import io.kuul.tool.sandbox.SandboxPaths;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * File tools. The path and size checks happen before these methods run, in {@code
 * SandboxCheckerImpl} (step c of the tool pipeline); paths resolve the same way in both places.
 */
public final class FileTools {

    private final Path base;

    /** {@code base}: project directory that relative paths resolve against. */
    public FileTools(Path base) {
        this.base = base.toAbsolutePath().normalize();
    }

    @Tool(
            name = "write_file",
            description =
                    "Write text to a file, replacing it if it exists. Parent directories are"
                            + " created. Only paths inside the sandbox are allowed.")
    @KuulRisk(ToolSpec.Risk.HIGH)
    public ToolResult writeFile(
            @ToolParam(description = "file path, relative to the project directory") String path,
            @ToolParam(description = "full text content of the file") String content) {
        Path file = SandboxPaths.resolve(base, path);
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
            Files.write(file, bytes);
            return ToolResult.ok("wrote " + bytes.length + " bytes to " + path);
        } catch (IOException e) {
            return ToolResult.error("could not write " + path + ": " + e.getMessage(), false);
        }
    }
}
