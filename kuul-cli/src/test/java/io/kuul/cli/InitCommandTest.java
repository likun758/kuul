package io.kuul.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.governance.config.ConfigLoader;
import io.kuul.governance.config.KuulConfig;
import io.kuul.governance.profile.ProfileLoader;
import io.kuul.governance.profile.ProfileRegistry;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InitCommandTest {

    @TempDir Path dir;

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    private int run(String... args) {
        return KuulCommand.execute(new PrintWriter(out, true), new PrintWriter(err, true), args);
    }

    @Test
    void createsTheWorkspaceTree() {
        Path ws = dir.resolve(".kuul");

        assertThat(run("--workspace", ws.toString(), "init")).isZero();

        for (String file :
                new String[] {
                    "kuul.yaml",
                    "mcp_servers.yaml",
                    "AGENTS.md",
                    "SOUL.md",
                    "USER.md",
                    "profiles/default.yaml"
                }) {
            assertThat(ws.resolve(file)).as(file).isRegularFile();
        }
        for (String d :
                new String[] {"skills", "memory", "plugins", "data", "logs/app", "logs/audit"}) {
            assertThat(ws.resolve(d)).as(d).isDirectory();
        }
        assertThat(out.toString()).contains("created").contains("kuul.yaml");
    }

    @Test
    void secondRunSkipsExistingFilesAndChangesNothing() throws Exception {
        Path ws = dir.resolve(".kuul");
        run("--workspace", ws.toString(), "init");
        Files.writeString(ws.resolve("SOUL.md"), "my own soul");
        out.getBuffer().setLength(0);

        assertThat(run("--workspace", ws.toString(), "init")).isZero();

        assertThat(Files.readString(ws.resolve("SOUL.md"))).isEqualTo("my own soul");
        assertThat(out.toString()).contains("exists, skipped").doesNotContain("created");
    }

    @Test
    void workspaceOptionAlsoWorksAfterTheSubcommand() {
        Path ws = dir.resolve("other");

        assertThat(run("init", "--workspace", ws.toString())).isZero();
        assertThat(ws.resolve("kuul.yaml")).isRegularFile();
    }

    @Test
    void generatedConfigAndDefaultProfileAreValid() {
        Path ws = dir.resolve(".kuul");
        run("--workspace", ws.toString(), "init");

        KuulConfig config =
                new ConfigLoader(Map.of("DEEPSEEK_API_KEY", "test-key")::get)
                        .load(ws.resolve("kuul.yaml"));
        ProfileRegistry profiles =
                ProfileRegistry.load(new ProfileLoader(config, ws, Map.<String, String>of()::get));

        assertThat(config.providers()).containsKey("deepseek");
        assertThat(profiles.errors()).isEmpty();
        assertThat(profiles.find("default")).isPresent();
    }

    @Test
    void chatNeedsTheFullJar() {
        assertThat(run("chat", "--message", "hi")).isEqualTo(1);
        assertThat(err.toString()).contains("kuul.jar");
    }
}
