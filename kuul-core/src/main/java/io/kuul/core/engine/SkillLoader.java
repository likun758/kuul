package io.kuul.core.engine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads {@code skills/<name>/SKILL.md}: YAML-style frontmatter ({@code name}, {@code description}
 * required) and a Markdown body. A Skill is prompt input only: it never registers a tool or grants
 * one, whatever its frontmatter says; tools it needs must be granted in the profile.
 */
public final class SkillLoader {

    private static final Logger LOG = LoggerFactory.getLogger(SkillLoader.class);
    private static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9-]{0,62}$");

    /** A Skill is a page of instructions, not a document dump. */
    static final long MAX_SKILL_BYTES = 64 * 1024;

    private final Path skillsDir;

    public SkillLoader(Path workspace) {
        this.skillsDir = workspace.toAbsolutePath().normalize().resolve("skills");
    }

    /** The valid referenced Skills, in the order given; invalid ones are skipped with a warning. */
    public List<BootstrapContext.Section> load(List<String> names) {
        List<BootstrapContext.Section> out = new ArrayList<>();
        for (String name : names) {
            loadOne(name).ifPresent(out::add);
        }
        return out;
    }

    private Optional<BootstrapContext.Section> loadOne(String name) {
        if (!NAME.matcher(name).matches()) {
            LOG.warn("skill name {} is not valid; skipped", name);
            return Optional.empty();
        }
        Path file = skillsDir.resolve(name).resolve("SKILL.md");
        if (!Files.isRegularFile(file)) {
            LOG.warn("skill {} not found at {}; skipped", name, file);
            return Optional.empty();
        }
        String text;
        try {
            if (Files.size(file) > MAX_SKILL_BYTES) {
                LOG.warn("skill {} is larger than {} bytes; skipped", name, MAX_SKILL_BYTES);
                return Optional.empty();
            }
            text = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            LOG.warn("skill {} could not be read; skipped", name);
            return Optional.empty();
        }
        if (!text.startsWith("---\n")) {
            LOG.warn("skill {} has no frontmatter; skipped", name);
            return Optional.empty();
        }
        int end = text.indexOf("\n---", 4);
        if (end < 0) {
            LOG.warn("skill {} frontmatter is not closed; skipped", name);
            return Optional.empty();
        }
        Map<String, String> front = frontmatter(text.substring(4, end));
        String description = front.get("description");
        if (front.get("name") == null || description == null) {
            LOG.warn("skill {} needs 'name' and 'description' in its frontmatter; skipped", name);
            return Optional.empty();
        }
        int bodyStart = text.indexOf('\n', end + 1);
        String body = bodyStart < 0 ? "" : text.substring(bodyStart + 1).strip();
        return Optional.of(new BootstrapContext.Section(name, description + "\n\n" + body));
    }

    /** Top-level {@code key: value} lines; nested or list values are ignored. */
    static Map<String, String> frontmatter(String yaml) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : yaml.lines().toList()) {
            int colon = line.indexOf(':');
            if (colon <= 0 || Character.isWhitespace(line.charAt(0))) {
                continue;
            }
            String value = line.substring(colon + 1).strip();
            if (value.length() >= 2
                    && (value.startsWith("\"") && value.endsWith("\"")
                            || value.startsWith("'") && value.endsWith("'"))) {
                value = value.substring(1, value.length() - 1);
            }
            if (!value.isEmpty()) {
                out.put(line.substring(0, colon).strip(), value);
            }
        }
        return out;
    }
}
