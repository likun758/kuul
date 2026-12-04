package io.kuul.tool.builtin;

import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.ToolContext;
import io.kuul.tool.KuulRisk;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Runs one whitelisted command. Never through a shell interpreter: {@link ProcessBuilder} gets the
 * command and its arguments as a list, so nothing is expanded or chained. The command name,
 * metacharacters and the whitelist are checked before this runs, in {@code SandboxCheckerImpl}. The
 * process gets a minimal environment (no secrets), a timeout and an output cap.
 */
public final class ShellTool {

    /** Default {@code timeout_seconds}. */
    public static final int DEFAULT_TIMEOUT_SECONDS = 30;

    /** Default {@code max_output_bytes} (64KB). */
    public static final long DEFAULT_MAX_OUTPUT_BYTES = 64 * 1024;

    private static final String TRUNCATED = "\n…(truncated)";
    private static final List<String> KEPT_ENV = List.of("PATH", "HOME", "LANG");

    private final SandboxPolicy global;
    private final Path base;

    /**
     * @param global the {@code sandbox} section of kuul.yaml (timeout, output cap, roots)
     * @param base project directory; commands run in the first allowed root under it
     */
    public ShellTool(SandboxPolicy global, Path base) {
        this.global = global == null ? SandboxPolicy.none() : global;
        this.base = base.toAbsolutePath().normalize();
    }

    @Tool(
            name = "shell",
            description =
                    "Run one whitelisted command with arguments (no shell: no pipes, redirects,"
                            + " chaining or expansion). Returns the exit code and output.")
    @KuulRisk(ToolSpec.Risk.HIGH)
    public ToolResult shell(
            @ToolParam(description = "command name from the whitelist, e.g. git") String command,
            @ToolParam(description = "arguments, one per item", required = false) List<String> args,
            ToolContext ctx) {
        List<String> argv = new ArrayList<>();
        argv.add(command);
        if (args != null) {
            argv.addAll(args);
        }
        java.util.Optional<Path> dir =
                io.kuul.tool.sandbox.SandboxPaths.shellWorkDir(global, ctx.profile(), base);
        if (dir.isEmpty()) {
            return ToolResult.failure(
                    ToolResult.Status.DENIED, "shell needs sandbox.file.allowed_paths");
        }
        try {
            java.nio.file.Files.createDirectories(dir.get());
        } catch (IOException e) {
            return ToolResult.error("could not create " + dir.get() + ": " + e.getMessage(), false);
        }
        ProcessBuilder pb = new ProcessBuilder(argv).directory(dir.get().toFile());
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        Map<String, String> kept = new java.util.HashMap<>();
        for (String k : KEPT_ENV) {
            if (env.containsKey(k)) {
                kept.put(k, env.get(k));
            }
        }
        env.clear();
        env.putAll(kept);

        int timeout = timeoutSeconds(ctx);
        long maxOutput = maxOutputBytes(ctx);
        Process process;
        try {
            process = pb.start();
        } catch (IOException e) {
            return ToolResult.error("could not start " + command + ": " + e.getMessage(), false);
        }
        OutputCollector collector = new OutputCollector(process.getInputStream(), maxOutput);
        Thread reader = Thread.ofVirtual().name("kuul-shell-output").start(collector);
        try {
            if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
                // children first, so nothing the command started keeps running
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                return ToolResult.error(command + " timed out after " + timeout + "s", false);
            }
            reader.join(TimeUnit.SECONDS.toMillis(2));
        } catch (InterruptedException e) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            return ToolResult.error("interrupted", false);
        }
        String output = collector.text();
        int exit = process.exitValue();
        if (exit != 0) {
            return ToolResult.error("exit " + exit + "\n" + output, false);
        }
        return ToolResult.ok("exit 0\n" + output);
    }

    private int timeoutSeconds(ToolContext ctx) {
        int t = DEFAULT_TIMEOUT_SECONDS;
        if (global.shell() != null && global.shell().timeoutSeconds() != null) {
            t = global.shell().timeoutSeconds();
        }
        SandboxPolicy.Shell narrowed = ctx.profile().policy().shell();
        if (narrowed != null && narrowed.timeoutSeconds() != null) {
            t = Math.min(t, narrowed.timeoutSeconds());
        }
        return t;
    }

    private long maxOutputBytes(ToolContext ctx) {
        long max = DEFAULT_MAX_OUTPUT_BYTES;
        if (global.shell() != null && global.shell().maxOutputBytes() != null) {
            max = global.shell().maxOutputBytes();
        }
        SandboxPolicy.Shell narrowed = ctx.profile().policy().shell();
        if (narrowed != null && narrowed.maxOutputBytes() != null) {
            max = Math.min(max, narrowed.maxOutputBytes());
        }
        return max;
    }

    /** Keeps the first {@code max} bytes and drains the rest so the process never blocks. */
    private static final class OutputCollector implements Runnable {
        private final InputStream in;
        private final long max;
        private final ByteArrayOutputStream kept = new ByteArrayOutputStream();
        private volatile boolean truncated;

        OutputCollector(InputStream in, long max) {
            this.in = in;
            this.max = max;
        }

        @Override
        public void run() {
            byte[] buf = new byte[8192];
            try (InputStream s = in) {
                int n;
                while ((n = s.read(buf)) >= 0) {
                    long room = max - kept.size();
                    if (room > 0) {
                        kept.write(buf, 0, (int) Math.min(room, n));
                    }
                    if (n > room) {
                        truncated = true;
                    }
                }
            } catch (IOException e) {
                truncated = true;
            }
        }

        String text() {
            String s = kept.toString(StandardCharsets.UTF_8);
            return truncated ? s + TRUNCATED : s;
        }
    }
}
