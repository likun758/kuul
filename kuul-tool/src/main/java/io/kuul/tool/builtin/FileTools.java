package io.kuul.tool.builtin;

import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.ToolContext;
import io.kuul.tool.KuulRisk;
import io.kuul.tool.sandbox.SandboxCheckerImpl;
import io.kuul.tool.sandbox.SandboxPaths;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * File tools. The path and size checks happen before these methods run, in {@code
 * SandboxCheckerImpl} (step c of the tool pipeline); paths resolve the same way in both places.
 */
public final class FileTools {

    /** At most this many entries are listed. */
    static final int MAX_ENTRIES = 1000;

    private final Path base;
    private final SandboxPolicy global;

    /** {@code base}: project directory that relative paths resolve against; default limits. */
    public FileTools(Path base) {
        this(base, SandboxPolicy.none());
    }

    /**
     * @param base project directory that relative paths resolve against
     * @param global the {@code sandbox} section of kuul.yaml (read size limit)
     */
    public FileTools(Path base, SandboxPolicy global) {
        this.base = base.toAbsolutePath().normalize();
        this.global = global == null ? SandboxPolicy.none() : global;
    }

    @Tool(name = "read_file", description = "Read a text file inside the sandbox.")
    public ToolResult readFile(
            @ToolParam(description = "file path, relative to the project directory") String path,
            ToolContext ctx) {
        Path file = SandboxPaths.resolve(base, path);
        long max = maxFileBytes(ctx);
        // never through a symlink swapped in after the check, and never more than the limit
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes((int) Math.min(max, Integer.MAX_VALUE - 1) + 1);
            if (bytes.length > max) {
                return ToolResult.error(
                        path + " is larger than max_file_bytes (" + max + ")", false);
            }
            return ToolResult.ok(new String(bytes, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return ToolResult.error("could not read " + path + ": " + e.getMessage(), false);
        }
    }

    private long maxFileBytes(ToolContext ctx) {
        long max = SandboxCheckerImpl.DEFAULT_MAX_FILE_BYTES;
        if (global.file() != null && global.file().maxFileBytes() != null) {
            max = global.file().maxFileBytes();
        }
        SandboxPolicy.File narrowed = ctx.profile().policy().file();
        if (narrowed != null && narrowed.maxFileBytes() != null) {
            max = Math.min(max, narrowed.maxFileBytes());
        }
        return max;
    }

    @Tool(
            name = "list_dir",
            description = "List a directory inside the sandbox; directories end with '/'.")
    public ToolResult listDir(
            @ToolParam(description = "directory path, relative to the project directory")
                    String path) {
        Path dir = SandboxPaths.resolve(base, path);
        if (!Files.isDirectory(dir)) {
            return ToolResult.error(path + " is not a directory", false);
        }
        try (Stream<Path> s = Files.list(dir)) {
            List<String> names =
                    s.sorted()
                            .limit(MAX_ENTRIES)
                            .map(p ->
                                    p.getFileName()
                                            + (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                                                    ? "/"
                                                    : ""))
                            .toList();
            return ToolResult.ok(names.isEmpty() ? "(empty)" : String.join("\n", names));
        } catch (IOException e) {
            return ToolResult.error("could not list " + path + ": " + e.getMessage(), false);
        }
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
            // never write through a symlink swapped in after the sandbox check
            try (OutputStream out =
                    Files.newOutputStream(
                            file,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING,
                            StandardOpenOption.WRITE,
                            LinkOption.NOFOLLOW_LINKS)) {
                out.write(bytes);
            }
            return ToolResult.ok("wrote " + bytes.length + " bytes to " + path);
        } catch (IOException e) {
            return ToolResult.error("could not write " + path + ": " + e.getMessage(), false);
        }
    }
}
