package io.kuul.governance.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.model.Profile;
import io.kuul.governance.config.ConfigException;
import io.kuul.governance.config.KuulConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProfileLoaderTest {

    private static final String DEFAULT =
            """
            name: default
            identity:
              agent_name: Helper
              description: general helper
              prompt_file: SOUL.md
            provider:
              name: deepseek
              temperature: 0.2
            tools: [http_get, write_file]
            policy:
              file: { allowed_paths: [./workspace/reports] }
              http: { allowed_domains: [api.weather.example] }
            channels: [cli]
            bootstrap: [AGENTS.md, SOUL.md, USER.md]
            settings:
              max_iterations: 8
              max_history_turns: 12
            """;

    @TempDir Path workspace;

    private final KuulConfig config =
            new KuulConfig(
                    Map.of(
                            "deepseek",
                            new KuulConfig.ProviderConfig(
                                    "deepseek",
                                    "openai-compatible",
                                    "https://api.deepseek.com",
                                    "k",
                                    "deepseek-chat",
                                    null)),
                    null,
                    null,
                    null,
                    null);

    @BeforeEach
    void bootstrapFiles() throws Exception {
        Files.createDirectories(workspace.resolve("profiles"));
        for (String f : List.of("AGENTS.md", "SOUL.md", "USER.md")) {
            Files.writeString(workspace.resolve(f), f);
        }
    }

    private ProfileLoader loader() {
        return new ProfileLoader(config, workspace, Map.<String, String>of()::get);
    }

    private Path profile(String file, String yaml) throws Exception {
        Path p = workspace.resolve("profiles").resolve(file);
        Files.writeString(p, yaml);
        return p;
    }

    private ConfigException failure(String yaml) throws Exception {
        Path file = profile("default.yaml", yaml);
        try {
            loader().load(file);
        } catch (ConfigException e) {
            return e;
        }
        throw new AssertionError("expected a ConfigException");
    }

    @Test
    void loadsAValidProfile() throws Exception {
        Profile p = loader().load(profile("default.yaml", DEFAULT));

        assertThat(p.name()).isEqualTo("default");
        assertThat(p.identity().agentName()).isEqualTo("Helper");
        assertThat(p.identity().promptFile()).isEqualTo("SOUL.md");
        assertThat(p.provider().name()).isEqualTo("deepseek");
        assertThat(p.provider().temperature()).isEqualTo(0.2);
        assertThat(p.tools()).containsExactly("http_get", "write_file");
        assertThat(p.policy().file().allowedPaths()).containsExactly("./workspace/reports");
        assertThat(p.policy().http().allowedDomains()).containsExactly("api.weather.example");
        assertThat(p.policy().shell()).isNull();
        assertThat(p.channels()).containsExactly("cli");
        assertThat(p.bootstrap()).containsExactly("AGENTS.md", "SOUL.md", "USER.md");
        assertThat(p.settings()).isEqualTo(new Profile.Settings(8, 12));
    }

    @Test
    void minimalProfileGetsTheDefaults() throws Exception {
        Profile p =
                loader().load(profile("mini.yaml", "name: mini\nprovider: { name: deepseek }\n"));

        assertThat(p.tools()).isEmpty();
        assertThat(p.channels()).containsExactly("cli");
        assertThat(p.bootstrap()).containsExactly("AGENTS.md", "SOUL.md", "USER.md");
        assertThat(p.settings()).isEqualTo(Profile.Settings.defaults());
        assertThat(p.identity().promptFile()).isEqualTo("SOUL.md");
    }

    @Test
    void badFieldIsReportedWithItsPointer() throws Exception {
        ConfigException e = failure(DEFAULT.replace("max_iterations: 8", "max_iterations: 0"));

        assertThat(e.file()).isEqualTo("profiles/default.yaml");
        assertThat(e.pointer()).isEqualTo("/settings/max_iterations");
    }

    @Test
    void unknownFieldIsRejected() throws Exception {
        ConfigException e = failure(DEFAULT + "tool: [oops]\n");

        assertThat(e.getMessage()).contains("tool");
    }

    @Test
    void identityTakesPromptFileOrPromptNotBoth() throws Exception {
        ConfigException e =
                failure(
                        DEFAULT.replace(
                                "prompt_file: SOUL.md", "prompt_file: SOUL.md\n  prompt: hi"));

        assertThat(e.pointer()).isEqualTo("/identity");
    }

    @Test
    void unknownProviderIsRejected() throws Exception {
        ConfigException e = failure(DEFAULT.replace("name: deepseek", "name: openai"));

        assertThat(e.pointer()).isEqualTo("/provider/name");
        assertThat(e.getMessage()).contains("openai").contains("deepseek");
    }

    @Test
    void nameMustMatchTheFileName() throws Exception {
        Path file = profile("other.yaml", DEFAULT);

        assertThatThrownBy(() -> loader().load(file))
                .isInstanceOf(ConfigException.class)
                .extracting(e -> ((ConfigException) e).pointer())
                .isEqualTo("/name");
    }

    @Test
    void missingBootstrapFileIsRejected() throws Exception {
        Files.delete(workspace.resolve("USER.md"));

        ConfigException e = failure(DEFAULT);

        assertThat(e.pointer()).isEqualTo("/bootstrap/2");
        assertThat(e.getMessage()).contains("USER.md");
    }

    @Test
    void bootstrapFileOutsideTheWorkspaceIsRejected() throws Exception {
        Files.writeString(workspace.getParent().resolve("outside.md"), "x");

        ConfigException e =
                failure(DEFAULT.replace("[AGENTS.md, SOUL.md, USER.md]", "[../outside.md]"));

        assertThat(e.pointer()).isEqualTo("/bootstrap/0");
    }

    @Test
    void missingSkillIsRejected() throws Exception {
        ConfigException e = failure(DEFAULT + "skills: [daily-report]\n");

        assertThat(e.pointer()).isEqualTo("/skills/0");
        assertThat(e.getMessage()).contains("daily-report");
    }

    @Test
    void skillNeedsNameAndDescriptionInItsFrontmatter() throws Exception {
        Path dir = Files.createDirectories(workspace.resolve("skills/daily-report"));
        Files.writeString(dir.resolve("SKILL.md"), "---\nname: daily-report\n---\nbody");

        ConfigException e = failure(DEFAULT + "skills: [daily-report]\n");
        assertThat(e.pointer()).isEqualTo("/skills/0");

        Files.writeString(
                dir.resolve("SKILL.md"),
                "---\nname: daily-report\ndescription: writes the report\n---\nbody");
        assertThat(
                        loader().load(profile("default.yaml", DEFAULT + "skills: [daily-report]\n"))
                                .skills())
                .containsExactly("daily-report");
    }

    @Test
    void plaintextSecretIsRejected() throws Exception {
        ConfigException e =
                failure(
                        DEFAULT.replace(
                                "temperature: 0.2",
                                "temperature: 0.2\n  fallback: { api_key: sk-plain-123 }"));

        assertThat(e.pointer()).isEqualTo("/provider/fallback/api_key");
        assertThat(e.getMessage()).contains("plain text").doesNotContain("sk-plain-123");
    }

    @Test
    void oneBadProfileDoesNotBlockTheOthers() throws Exception {
        profile("default.yaml", DEFAULT);
        profile("broken.yaml", "name: broken\nprovider: { name: nope }\n");
        profile("notes.txt", "ignored");

        ProfileRegistry registry = ProfileRegistry.load(loader());

        assertThat(registry.names()).containsExactly("default");
        assertThat(registry.find("default")).isPresent();
        assertThat(registry.find("broken")).isEmpty();
        assertThat(registry.errors())
                .singleElement()
                .satisfies(err -> assertThat(err.file()).isEqualTo("profiles/broken.yaml"));
    }

    @Test
    void noProfilesDirectoryMeansNoProfiles() throws Exception {
        Files.delete(workspace.resolve("profiles"));

        ProfileRegistry registry = ProfileRegistry.load(loader());

        assertThat(registry.names()).isEmpty();
        assertThat(registry.errors()).isEmpty();
    }

    @Test
    void anEmptyChannelListIsRejected() throws Exception {
        ConfigException e = failure(DEFAULT.replace("channels: [cli]", "channels: []"));

        assertThat(e.pointer()).isEqualTo("/channels");
    }
}
