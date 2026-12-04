package io.kuul.core.engine;

import io.kuul.core.model.Profile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads the prompt inputs that live in the workspace: the identity, the bootstrap files and the
 * profile's Skills. Re-reads them on every turn, so edits take effect immediately. Files are prompt
 * input only, never tools.
 */
public final class ContextLoader {

    static final String DEFAULT_IDENTITY_FILE = "SOUL.md";
    static final String AGENTS_FILE = "AGENTS.md";
    static final String USER_FILE = "USER.md";

    private static final Logger LOG = LoggerFactory.getLogger(ContextLoader.class);

    private final Path workspace;
    private final SkillLoader skills;

    public ContextLoader(Path workspace) {
        this.workspace = workspace.toAbsolutePath().normalize();
        this.skills = new SkillLoader(this.workspace);
    }

    public BootstrapContext load(Profile profile) {
        String identityFile = identityFile(profile);
        String inline = profile.identity() == null ? null : profile.identity().prompt();
        String identity =
                inline != null && !inline.isBlank() ? inline : read(identityFile).orElse("");

        List<BootstrapContext.Section> sections = new ArrayList<>();
        List<String> listed = profile.bootstrap();
        // fixed order: AGENTS.md, USER.md, then any other listed file in list order
        for (String fixed : List.of(AGENTS_FILE, USER_FILE)) {
            if (listed.contains(fixed)) {
                read(fixed)
                        .ifPresent(text -> sections.add(new BootstrapContext.Section(fixed, text)));
            }
        }
        for (String name : listed) {
            if (identityFile.equals(name)
                    || DEFAULT_IDENTITY_FILE.equals(name)
                    || AGENTS_FILE.equals(name)
                    || USER_FILE.equals(name)) {
                continue;
            }
            read(name).ifPresent(text -> sections.add(new BootstrapContext.Section(name, text)));
        }
        return new BootstrapContext(identity, sections, skills.load(profile.skills()));
    }

    private static String identityFile(Profile profile) {
        if (profile.identity() == null
                || profile.identity().promptFile() == null
                || profile.identity().promptFile().isBlank()) {
            return DEFAULT_IDENTITY_FILE;
        }
        return profile.identity().promptFile();
    }

    private Optional<String> read(String name) {
        Path file = workspace.resolve(name).normalize();
        if (!Files.isRegularFile(file)) {
            LOG.warn("bootstrap file {} not found; skipped", name);
            return Optional.empty();
        }
        try {
            // resolve symlinks before the containment check
            Path real = file.toRealPath();
            if (!real.startsWith(workspace.toRealPath())) {
                LOG.warn("bootstrap file {} is outside the workspace; skipped", name);
                return Optional.empty();
            }
            return Optional.of(Files.readString(real, StandardCharsets.UTF_8).strip());
        } catch (IOException e) {
            LOG.warn(
                    "bootstrap file {} could not be read: {}",
                    name,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return Optional.empty();
        }
    }
}
