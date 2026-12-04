package io.kuul.governance.profile;

import com.networknt.schema.Schema;
import io.kuul.core.model.Profile;
import io.kuul.governance.config.ConfigException;
import io.kuul.governance.config.ConfigLoader;
import io.kuul.governance.config.KuulConfig;
import io.kuul.governance.config.SecretResolver;
import io.kuul.governance.schema.JsonSchemas;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Loads {@code profiles/<name>.yaml}: plaintext-secret check and secret resolution → JSON Schema →
 * cross-checks (name = file name, provider declared in kuul.yaml, bootstrap files and Skills exist)
 * → {@link Profile}. Every error is a {@link ConfigException} with the file and field pointer.
 */
public final class ProfileLoader {

    static final List<String> DEFAULT_BOOTSTRAP = List.of("AGENTS.md", "SOUL.md", "USER.md");
    static final String DEFAULT_IDENTITY_FILE = "SOUL.md";

    private static final Logger LOG = LoggerFactory.getLogger(ProfileLoader.class);
    private static final YAMLMapper YAML = YAMLMapper.builder().build();
    private static final Schema SCHEMA = JsonSchemas.load("schema/profile.schema.json");

    private final KuulConfig config;
    private final Path workspace;
    private final UnaryOperator<String> env;

    public ProfileLoader(KuulConfig config, Path workspace, UnaryOperator<String> env) {
        this.config = config;
        this.workspace = workspace.toAbsolutePath().normalize();
        this.env = env;
    }

    /** Production loader reading secrets from the process environment. */
    public ProfileLoader(KuulConfig config, Path workspace) {
        this(config, workspace, System::getenv);
    }

    /** The profile files in {@code profiles/}, sorted by name; none if the directory is absent. */
    public List<Path> files() {
        Path dir = workspace.resolve("profiles");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = String.valueOf(p.getFileName());
                        return n.endsWith(".yaml") || n.endsWith(".yml");
                    })
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new ConfigException(
                    "profiles/", null, "cannot list profiles: " + e.getMessage(), e);
        }
    }

    public Profile load(Path file) {
        String baseName = String.valueOf(file.getFileName());
        String fileName = "profiles/" + baseName;
        String stem = baseName.replaceFirst("\\.ya?ml$", "");
        JsonNode raw;
        try {
            raw = YAML.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (JacksonException e) {
            throw new ConfigException(fileName, null, "invalid YAML: " + e.getOriginalMessage(), e);
        } catch (IOException e) {
            throw new ConfigException(fileName, null, "cannot read: " + e.getMessage(), e);
        }
        if (raw == null || raw.isMissingNode() || raw.isNull()) {
            throw new ConfigException(fileName, null, "file is empty");
        }
        // secrets first: a plaintext key is reported as such, wherever it appears
        JsonNode node = new SecretResolver(env, workspace).resolve(raw, fileName);
        JsonSchemas.validate(SCHEMA, node, fileName);

        String name = node.path("name").asString();
        if (!name.equals(stem)) {
            throw new ConfigException(
                    fileName,
                    "/name",
                    "name '" + name + "' must match the file name '" + stem + "'");
        }
        JsonNode provider = node.path("provider");
        String providerName = provider.path("name").asString();
        if (!config.providers().containsKey(providerName)) {
            throw new ConfigException(
                    fileName,
                    "/provider/name",
                    "provider '"
                            + providerName
                            + "' is not declared in kuul.yaml (declared: "
                            + String.join(", ", config.providers().keySet())
                            + ")");
        }
        if (!provider.path("fallback").isMissingNode()) {
            LOG.warn("{}: provider.fallback is an extension point and is ignored", fileName);
        }

        JsonNode identity = node.path("identity");
        String prompt = text(identity.path("prompt"));
        String promptFile = text(identity.path("prompt_file"));
        if (prompt == null && promptFile == null) {
            promptFile = DEFAULT_IDENTITY_FILE;
        }
        if (prompt == null) {
            requireWorkspaceFile(promptFile, fileName, "/identity/prompt_file");
        }

        List<String> bootstrap = strings(node.path("bootstrap"), DEFAULT_BOOTSTRAP);
        for (int i = 0; i < bootstrap.size(); i++) {
            requireWorkspaceFile(bootstrap.get(i), fileName, "/bootstrap/" + i);
        }
        List<String> skills = strings(node.path("skills"), List.of());
        for (int i = 0; i < skills.size(); i++) {
            requireSkill(skills.get(i), fileName, "/skills/" + i);
        }

        JsonNode settings = node.path("settings");
        return new Profile(
                name,
                new Profile.Identity(
                        text(identity.path("agent_name")),
                        text(identity.path("description")),
                        promptFile,
                        prompt),
                new Profile.ProviderRef(
                        providerName,
                        provider.path("temperature").isNumber()
                                ? provider.path("temperature").asDouble()
                                : null),
                strings(node.path("tools"), List.of()),
                skills,
                ConfigLoader.sandbox(node.path("policy")),
                strings(node.path("channels"), Profile.DEFAULT_CHANNELS),
                bootstrap,
                new Profile.Settings(
                        settings.path("max_iterations")
                                .asInt(Profile.Settings.DEFAULT_MAX_ITERATIONS),
                        settings.path("max_history_turns")
                                .asInt(Profile.Settings.DEFAULT_MAX_HISTORY_TURNS)));
    }

    private void requireWorkspaceFile(String name, String fileName, String pointer) {
        Path file = workspace.resolve(name).normalize();
        if (!file.startsWith(workspace)) {
            throw new ConfigException(
                    fileName, pointer, "'" + name + "' is outside the workspace " + workspace);
        }
        if (!Files.isRegularFile(file)) {
            throw new ConfigException(
                    fileName, pointer, "file '" + name + "' not found in " + workspace);
        }
    }

    private void requireSkill(String skill, String fileName, String pointer) {
        Path file = workspace.resolve("skills").resolve(skill).resolve("SKILL.md");
        if (!Files.isRegularFile(file)) {
            throw new ConfigException(
                    fileName, pointer, "skill '" + skill + "' not found: expected " + file);
        }
        JsonNode front;
        try {
            front = frontmatter(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | JacksonException e) {
            throw new ConfigException(
                    fileName, pointer, "skill '" + skill + "' has unreadable frontmatter", e);
        }
        if (text(front.path("name")) == null || text(front.path("description")) == null) {
            throw new ConfigException(
                    fileName,
                    pointer,
                    "skill '" + skill + "': SKILL.md frontmatter needs 'name' and 'description'");
        }
    }

    /** The YAML between the leading {@code ---} lines, or a missing node. */
    static JsonNode frontmatter(String markdown) {
        String text = markdown.replace("\r\n", "\n");
        if (!text.startsWith("---\n")) {
            return YAML.missingNode();
        }
        int end = text.indexOf("\n---", 4);
        if (end < 0) {
            return YAML.missingNode();
        }
        JsonNode node = YAML.readTree(text.substring(4, end));
        return node == null ? YAML.missingNode() : node;
    }

    private static String text(JsonNode node) {
        return node.isMissingNode() || node.isNull() || node.asString().isBlank()
                ? null
                : node.asString();
    }

    private static List<String> strings(JsonNode node, List<String> fallback) {
        if (node.isMissingNode() || node.isNull()) {
            return fallback;
        }
        List<String> out = new ArrayList<>();
        node.values().forEach(v -> out.add(v.asString()));
        return out;
    }
}
