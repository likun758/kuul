package io.kuul.governance.config;

import com.networknt.schema.Schema;
import io.kuul.core.model.SandboxPolicy;
import io.kuul.governance.schema.JsonSchemas;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Loads {@code kuul.yaml}: parse YAML → validate against {@code schema/kuul.schema.json} → resolve
 * secrets → typed {@link KuulConfig}. Every error is a {@link ConfigException} naming the file and
 * the field's JSON Pointer.
 */
public final class ConfigLoader {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();
    private static final Pattern DURATION = Pattern.compile("(\\d+)(ms|s|m|h)");

    private final UnaryOperator<String> env;
    private final Schema schema;

    /** Production loader reading secrets from the process environment. */
    public ConfigLoader() {
        this(System::getenv);
    }

    public ConfigLoader(UnaryOperator<String> env) {
        this.env = env;
        this.schema = JsonSchemas.load("schema/kuul.schema.json");
    }

    public KuulConfig load(Path file) {
        Path fileName = file.getFileName();
        String name = fileName == null ? file.toString() : fileName.toString();
        if (fileName == null || !Files.isRegularFile(file)) {
            throw new ConfigException(name, null, "file not found: " + file.toAbsolutePath());
        }
        JsonNode raw;
        try {
            raw = YAML.readTree(file.toFile());
        } catch (JacksonException e) {
            throw new ConfigException(name, null, "invalid YAML: " + e.getOriginalMessage(), e);
        }
        if (raw == null || raw.isMissingNode() || raw.isNull()) {
            throw new ConfigException(name, null, "file is empty");
        }
        JsonSchemas.validate(schema, raw, name);
        Path baseDir = file.toAbsolutePath().getParent();
        JsonNode resolved = new SecretResolver(env, baseDir).resolve(raw, name);
        KuulConfig config = map(resolved, name);
        requireWorkspaceOutsideAllowedRoots(config.sandbox(), baseDir, name);
        return config;
    }

    private static KuulConfig map(JsonNode root, String name) {
        Map<String, KuulConfig.ProviderConfig> providers = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : root.path("providers").properties()) {
            JsonNode p = e.getValue();
            String pointer = "/providers/" + e.getKey();
            providers.put(
                    e.getKey(),
                    new KuulConfig.ProviderConfig(
                            e.getKey(),
                            p.path("type").asString(),
                            p.path("base_url").asString(),
                            text(p.path("api_key")),
                            p.path("model").asString(),
                            duration(p.path("timeout"), name, pointer + "/timeout")));
        }
        JsonNode server = root.path("server");
        JsonNode tls = server.path("tls");
        JsonNode agent = root.path("agent");
        return new KuulConfig(
                providers,
                sandbox(root.path("sandbox")),
                new KuulConfig.Server(
                        server.path("port").asInt(KuulConfig.Server.DEFAULT_PORT),
                        new KuulConfig.Tls(
                                tls.path("enabled").asBoolean(false),
                                text(tls.path("cert")),
                                text(tls.path("key")),
                                text(tls.path("keystore")),
                                text(tls.path("keystore_password"))),
                        strings(server.path("cors").path("allowed_origins")).orElse(null)),
                new KuulConfig.Session(
                        duration(
                                root.path("session").path("idle_timeout"),
                                name,
                                "/session/idle_timeout")),
                new KuulConfig.Agent(
                        duration(agent.path("deadline"), name, "/agent/deadline"),
                        duration(agent.path("tool_timeout"), name, "/agent/tool_timeout")));
    }

    /**
     * No {@code allowed_paths} root may contain the workspace: config, profiles, Skills, plugins
     * and the audit log live there, and shell commands run inside the first root.
     */
    private static void requireWorkspaceOutsideAllowedRoots(
            SandboxPolicy sandbox, Path workspace, String name) {
        if (sandbox.file() == null || sandbox.file().allowedPaths() == null || workspace == null) {
            return;
        }
        Path ws = real(workspace);
        Path parent = workspace.getParent();
        Path project = parent == null ? workspace : parent;
        List<String> roots = sandbox.file().allowedPaths();
        for (int i = 0; i < roots.size(); i++) {
            Path root = real(project.resolve(roots.get(i)).normalize());
            if (ws.startsWith(root)) {
                throw new ConfigException(
                        name,
                        "/sandbox/file/allowed_paths/" + i,
                        "'"
                                + roots.get(i)
                                + "' contains the kuul workspace (.kuul/); allow a subdirectory"
                                + " such as ./workspace instead");
            }
        }
    }

    private static Path real(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        try {
            return Files.exists(abs) ? abs.toRealPath() : abs;
        } catch (java.io.IOException e) {
            return abs;
        }
    }

    /** Maps a {@code sandbox} / {@code policy} node; absent sections stay {@code null}. */
    public static SandboxPolicy sandbox(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return SandboxPolicy.none();
        }
        JsonNode f = node.path("file");
        JsonNode s = node.path("shell");
        JsonNode h = node.path("http");
        return new SandboxPolicy(
                f.isMissingNode()
                        ? null
                        : new SandboxPolicy.File(
                                strings(f.path("allowed_paths")).orElse(null),
                                longs(f.path("max_file_bytes"))),
                s.isMissingNode()
                        ? null
                        : new SandboxPolicy.Shell(
                                strings(s.path("allowed_commands")).orElse(null),
                                ints(s.path("timeout_seconds")),
                                longs(s.path("max_output_bytes"))),
                h.isMissingNode()
                        ? null
                        : new SandboxPolicy.Http(
                                strings(h.path("allowed_domains")).orElse(null),
                                longs(h.path("max_response_bytes")),
                                ints(h.path("max_redirects"))));
    }

    /** Parses {@code 500ms}, {@code 60s}, {@code 30m}, {@code 1h}; absent → {@code null}. */
    public static Duration duration(JsonNode node, String file, String pointer) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        Matcher m = DURATION.matcher(node.asString());
        if (!m.matches()) {
            throw new ConfigException(
                    file, pointer, "expected a duration like 500ms, 60s, 30m or 1h");
        }
        try {
            long n = Long.parseLong(m.group(1));
            Duration d =
                    switch (m.group(2)) {
                        case "ms" -> Duration.ofMillis(n);
                        case "s" -> Duration.ofSeconds(n);
                        case "m" -> Duration.ofMinutes(n);
                        default -> Duration.ofHours(n);
                    };
            if (d.isZero()) {
                throw new ConfigException(file, pointer, "duration must be greater than zero");
            }
            return d;
        } catch (NumberFormatException | ArithmeticException e) {
            throw new ConfigException(file, pointer, "duration is too large", e);
        }
    }

    private static String text(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node.asString();
    }

    /**
     * Absent → empty Optional ("not set, inherit"); present but empty → empty list ("allow none").
     */
    private static Optional<List<String>> strings(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return Optional.empty();
        }
        List<String> out = new ArrayList<>();
        node.values().forEach(v -> out.add(v.asString()));
        return Optional.of(out);
    }

    private static Long longs(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node.asLong();
    }

    private static Integer ints(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? null : node.asInt();
    }
}
