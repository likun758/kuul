package io.kuul.tool.sandbox;

import io.kuul.core.model.Profile;
import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.SandboxChecker;
import io.kuul.core.tool.SandboxDecision;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Sandbox check (step c of the tool pipeline), simplified for US-2: HTTP host whitelist and file
 * root containment after resolving symlinks. The global {@code sandbox} in kuul.yaml is the upper
 * bound; a profile's {@code policy} can only narrow it, so a target must pass both. A missing
 * global section allows nothing. Shell rules and full hardening come in US-4.
 */
public final class SandboxCheckerImpl implements SandboxChecker {

    /** Built-in tools that touch nothing the sandbox governs (memory is scoped by the engine). */
    static final Set<String> NO_SANDBOX_NEEDED = Set.of("save_memory", "recall_memory");

    /** Characters a shell would interpret; refused anywhere in a command or argument. */
    private static final Pattern SHELL_META = Pattern.compile("[;|&$`<>\r\n]");

    /** Default {@code max_file_bytes} when neither kuul.yaml nor the profile sets one. */
    public static final long DEFAULT_MAX_FILE_BYTES = 1024 * 1024;

    private final SandboxPolicy global;
    private final Path base;
    private final Path workspace;

    /** Workspace assumed at {@code <base>/.kuul}. */
    public SandboxCheckerImpl(SandboxPolicy global, Path base) {
        this(global, base, base.resolve(".kuul"));
    }

    /**
     * @param global the {@code sandbox} section of kuul.yaml
     * @param base project directory that relative paths resolve against
     * @param workspace the kuul workspace; never reachable by file tools, whatever {@code
     *     allowed_paths} says (config, profiles and the audit log live there)
     */
    public SandboxCheckerImpl(SandboxPolicy global, Path base, Path workspace) {
        this.global = global == null ? SandboxPolicy.none() : global;
        this.base = base.toAbsolutePath().normalize();
        this.workspace = workspace.toAbsolutePath().normalize();
    }

    @Override
    public SandboxDecision check(Profile profile, ToolSpec tool, JsonNode input) {
        if (tool.source() != ToolSpec.Source.BUILTIN) {
            return SandboxDecision.allow();
        }
        return switch (tool.name()) {
            case "http_get", "http_post" -> checkUrl(profile, input.path("url").asString(""));
            case "read_file" -> checkRead(profile, input.path("path").asString(""));
            case "list_dir" -> checkPath(profile, input.path("path").asString(""));
            case "write_file" -> checkWrite(profile, input);
            case "shell" -> checkShell(profile, input);
            default ->
                    NO_SANDBOX_NEEDED.contains(tool.name())
                            ? SandboxDecision.allow()
                            : SandboxDecision.deny(
                                    "built-in tool '"
                                            + tool.name()
                                            + "' has no sandbox rule; it cannot run");
        };
    }

    @Override
    public SandboxDecision checkRedirect(Profile profile, ToolSpec tool, URI target) {
        return checkUri(profile, target);
    }

    private SandboxDecision checkUrl(Profile profile, String url) {
        if (url.isBlank()) {
            return SandboxDecision.deny("missing url");
        }
        try {
            return checkUri(profile, new URI(url));
        } catch (URISyntaxException e) {
            return SandboxDecision.deny("not a valid URL: " + url);
        }
    }

    private SandboxDecision checkUri(Profile profile, URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return SandboxDecision.deny("only http and https URLs are allowed, not '" + uri + "'");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty()) {
            return SandboxDecision.deny("URL has no host: " + uri);
        }
        List<String> allowed = global.http() == null ? null : global.http().allowedDomains();
        if (allowed == null || allowed.isEmpty()) {
            return SandboxDecision.deny(
                    "HTTP is not enabled: kuul.yaml sandbox.http.allowed_domains is empty");
        }
        if (!hostMatches(host, allowed)) {
            return SandboxDecision.deny(
                    "host " + host + " is not in kuul.yaml sandbox.http.allowed_domains");
        }
        SandboxPolicy.Http narrowed = profile.policy().http();
        if (narrowed != null
                && narrowed.allowedDomains() != null
                && !hostMatches(host, narrowed.allowedDomains())) {
            return SandboxDecision.deny(
                    "host "
                            + host
                            + " is not in profile '"
                            + profile.name()
                            + "' policy.http.allowed_domains");
        }
        return SandboxDecision.allow();
    }

    /** Exact host, or {@code *.suffix} for subdomains (not the bare suffix). */
    static boolean hostMatches(String host, List<String> patterns) {
        for (String raw : patterns) {
            String p = raw.toLowerCase(Locale.ROOT);
            if (p.startsWith("*.")) {
                if (host.endsWith(p.substring(1)) && host.length() > p.length() - 1) {
                    return true;
                }
            } else if (host.equals(p)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Shell: no metacharacters, a command name (not a path), an argument list that starts with an
     * allowed entry ({@code ls}, or with a fixed subcommand like {@code git status}), in both the
     * global list and the profile's, and every path-like argument inside the file sandbox.
     */
    private SandboxDecision checkShell(Profile profile, JsonNode input) {
        String command = input.path("command").asString("");
        if (command.isBlank()) {
            return SandboxDecision.deny("missing command");
        }
        List<String> allowed = global.shell() == null ? null : global.shell().allowedCommands();
        if (allowed == null || allowed.isEmpty()) {
            return SandboxDecision.deny(
                    "shell is not enabled: kuul.yaml sandbox.shell.allowed_commands is empty");
        }
        List<String> argv = new ArrayList<>();
        argv.add(command);
        for (JsonNode a : input.path("args").values()) {
            argv.add(a.asString(""));
        }
        for (String part : argv) {
            if (SHELL_META.matcher(part).find()) {
                return SandboxDecision.deny(
                        "shell metacharacters are not allowed (; | & $ ` < > or a line break): "
                                + part.strip());
            }
        }
        if (command.contains("/") || command.contains("\\")) {
            return SandboxDecision.deny("give the command name, not a path: " + command);
        }
        if (!startsWithEntry(argv, allowed)) {
            return SandboxDecision.deny(
                    String.join(" ", argv.subList(0, Math.min(2, argv.size())))
                            + " is not in kuul.yaml sandbox.shell.allowed_commands");
        }
        SandboxPolicy.Shell narrowed = profile.policy().shell();
        if (narrowed != null
                && narrowed.allowedCommands() != null
                && !startsWithEntry(argv, narrowed.allowedCommands())) {
            return SandboxDecision.deny(
                    command
                            + " is not in profile '"
                            + profile.name()
                            + "' policy.shell.allowed_commands");
        }
        Optional<Path> workDir = SandboxPaths.shellWorkDir(global, profile, base);
        if (workDir.isEmpty()) {
            return SandboxDecision.deny(
                    "shell needs sandbox.file.allowed_paths: commands run inside the first root");
        }
        SandboxDecision root = checkPath(profile, workDir.get().toString());
        if (!root.allowed()) {
            return SandboxDecision.deny("shell working directory: " + root.reason());
        }
        for (String arg : argv.subList(1, argv.size())) {
            SandboxDecision d = checkShellArgument(profile, workDir.get(), arg);
            if (!d.allowed()) {
                return SandboxDecision.deny("argument " + arg + ": " + d.reason());
            }
        }
        return SandboxDecision.allow();
    }

    /**
     * An argument with {@code /}, {@code \\}, {@code ..} or a leading {@code ~} must be (as a
     * whole, or as the value of {@code --opt=value}) a path inside the allowed roots; such text
     * glued to a short option ({@code -o/etc/x}, {@code -C..}) is refused. Any other argument can
     * only name something in the working directory; if that exists, its real path is checked too (a
     * symlink there could point anywhere).
     */
    private SandboxDecision checkShellArgument(Profile profile, Path workDir, String arg) {
        boolean risky =
                arg.contains("/")
                        || arg.contains("\\")
                        || arg.contains("..")
                        || arg.startsWith("~");
        if (!risky) {
            // the whole argument, and the value glued to a short option (-Cdata) or after "=",
            // may name an entry of the work dir; an existing one is checked by its real path
            List<String> names = new ArrayList<>();
            names.add(arg);
            if (arg.startsWith("-")) {
                for (int i = 2; i < arg.length(); i++) {
                    names.add(arg.substring(i));
                }
            }
            int eqAt = arg.indexOf('=');
            if (eqAt >= 0) {
                names.add(arg.substring(eqAt + 1));
            }
            return checkExistingNames(profile, workDir, names);
        }
        if (arg.startsWith("~")) {
            return SandboxDecision.deny("paths starting with ~ are not allowed");
        }
        if (arg.contains("..")) {
            // the program resolves ".." on disk, through symlinks; never trust it
            return SandboxDecision.deny(".. is not allowed in shell arguments");
        }
        String path = arg;
        int eq = arg.indexOf('=');
        if (!arg.startsWith("-") && eq >= 0) {
            // key=value (dd of=/x): the value is what the program opens
            path = arg.substring(eq + 1);
            if (path.isEmpty() || path.startsWith("~")) {
                return SandboxDecision.deny("not a usable path");
            }
        }
        if (arg.startsWith("-")) {
            if (eq < 0) {
                return SandboxDecision.deny(
                        "a path glued to an option is not allowed; use --option=path");
            }
            path = arg.substring(eq + 1);
            if (path.startsWith("-") || path.startsWith("~") || path.isEmpty()) {
                return SandboxDecision.deny("not a usable path");
            }
        }
        return checkPath(profile, workDir.resolve(path).normalize().toString());
    }

    /** Names that exist in the work dir must pass the file sandbox by their real path. */
    private SandboxDecision checkExistingNames(Profile profile, Path workDir, List<String> names) {
        for (String name : names) {
            Path named = name.isEmpty() ? null : workDir.resolve(name).normalize();
            if (named == null || !Files.exists(named, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            SandboxDecision d = checkPath(profile, named.toString());
            if (!d.allowed()) {
                return d;
            }
        }
        return SandboxDecision.allow();
    }

    /** True when {@code argv} begins with every word of one of the entries. */
    static boolean startsWithEntry(List<String> argv, List<String> entries) {
        for (String entry : entries) {
            List<String> words = List.of(entry.strip().split("\\s+"));
            if (!words.isEmpty()
                    && argv.size() >= words.size()
                    && argv.subList(0, words.size()).equals(words)) {
                return true;
            }
        }
        return false;
    }

    private SandboxDecision checkRead(Profile profile, String raw) {
        SandboxDecision path = checkPath(profile, raw);
        if (!path.allowed()) {
            return path;
        }
        long max = maxFileBytes(profile);
        try {
            Path real = SandboxPaths.real(SandboxPaths.resolve(base, raw));
            if (Files.isRegularFile(real) && Files.size(real) > max) {
                return SandboxDecision.deny(
                        "file " + raw + " is larger than max_file_bytes (" + max + ")");
            }
        } catch (IOException e) {
            return SandboxDecision.deny("path " + raw + " cannot be resolved safely");
        }
        return SandboxDecision.allow();
    }

    private SandboxDecision checkWrite(Profile profile, JsonNode input) {
        SandboxDecision path = checkPath(profile, input.path("path").asString(""));
        if (!path.allowed()) {
            return path;
        }
        long max = maxFileBytes(profile);
        long size = input.path("content").asString("").getBytes(StandardCharsets.UTF_8).length;
        if (size > max) {
            return SandboxDecision.deny("content is " + size + " bytes; max_file_bytes is " + max);
        }
        return SandboxDecision.allow();
    }

    private SandboxDecision checkPath(Profile profile, String raw) {
        if (raw.isBlank()) {
            return SandboxDecision.deny("missing path");
        }
        List<String> roots = global.file() == null ? null : global.file().allowedPaths();
        if (roots == null || roots.isEmpty()) {
            return SandboxDecision.deny(
                    "file access is not enabled: kuul.yaml sandbox.file.allowed_paths is empty");
        }
        Path target;
        try {
            target = SandboxPaths.real(SandboxPaths.resolve(base, raw));
        } catch (IOException e) {
            return SandboxDecision.deny("path " + raw + " cannot be resolved safely");
        }
        Optional<Path> protectedRoot = realRoot(workspace.toString());
        if (protectedRoot.isPresent() && target.startsWith(protectedRoot.get())) {
            return SandboxDecision.deny(
                    "path " + raw + " is inside the kuul workspace, which tools cannot touch");
        }
        if (!within(target, roots)) {
            return SandboxDecision.deny(
                    "path " + raw + " is outside kuul.yaml sandbox.file.allowed_paths");
        }
        SandboxPolicy.File narrowed = profile.policy().file();
        if (narrowed != null
                && narrowed.allowedPaths() != null
                && !within(target, narrowed.allowedPaths())) {
            return SandboxDecision.deny(
                    "path "
                            + raw
                            + " is outside profile '"
                            + profile.name()
                            + "' policy.file.allowed_paths");
        }
        return SandboxDecision.allow();
    }

    private boolean within(Path realTarget, List<String> roots) {
        for (String root : roots) {
            Optional<Path> real = realRoot(root);
            if (real.isPresent() && realTarget.startsWith(real.get())) {
                return true;
            }
        }
        return false;
    }

    /** The root's real path; empty when it cannot be resolved, so it grants nothing. */
    private Optional<Path> realRoot(String root) {
        try {
            return Optional.of(SandboxPaths.real(SandboxPaths.resolve(base, root)));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private long maxFileBytes(Profile profile) {
        long max = DEFAULT_MAX_FILE_BYTES;
        if (global.file() != null && global.file().maxFileBytes() != null) {
            max = global.file().maxFileBytes();
        }
        SandboxPolicy.File narrowed = profile.policy().file();
        if (narrowed != null && narrowed.maxFileBytes() != null) {
            max = Math.min(max, narrowed.maxFileBytes());
        }
        return max;
    }
}
