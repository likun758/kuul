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
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Sandbox check (step c of the tool pipeline), simplified for US-2: HTTP host whitelist and file
 * root containment after resolving symlinks. The global {@code sandbox} in kuul.yaml is the upper
 * bound; a profile's {@code policy} can only narrow it, so a target must pass both. A missing
 * global section allows nothing. Shell rules and full hardening come in US-4.
 */
public final class SandboxCheckerImpl implements SandboxChecker {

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
            case "read_file", "list_dir" -> checkPath(profile, input.path("path").asString(""));
            case "write_file" -> checkWrite(profile, input);
            default -> SandboxDecision.allow();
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
