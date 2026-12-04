package io.kuul.tool.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.model.Profile;
import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A profile's {@code policy} is intersected with the global {@code sandbox}: it can narrow every
 * limit, and a wider value never widens access. Enforced in one place, at check time.
 */
class PolicyNarrowingTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path tmp;
    private Path base;

    private static final SandboxPolicy GLOBAL =
            new SandboxPolicy(
                    new SandboxPolicy.File(List.of("./workspace"), 100L),
                    new SandboxPolicy.Shell(List.of("ls", "git"), 30, 1024L),
                    new SandboxPolicy.Http(List.of("api.example"), 1024L, 3));

    @BeforeEach
    void setUp() throws Exception {
        base = Files.createDirectories(tmp.resolve("project"));
        Files.createDirectories(base.resolve("workspace"));
        Files.createDirectories(base.resolve("other"));
    }

    private static Profile profile(SandboxPolicy policy) {
        return new Profile(
                "p",
                null,
                new Profile.ProviderRef("x", null),
                null,
                null,
                policy,
                null,
                null,
                null);
    }

    private boolean allowed(Profile p, String tool, JsonNode args) {
        ToolSpec spec =
                new ToolSpec(
                        tool, "", JSON.readTree("{}"), ToolSpec.Risk.LOW, ToolSpec.Source.BUILTIN);
        return new SandboxCheckerImpl(GLOBAL, base).check(p, spec, args).allowed();
    }

    @Test
    void widerListsNeverWiden() {
        Profile wider =
                profile(
                        new SandboxPolicy(
                                new SandboxPolicy.File(
                                        List.of("./workspace", "./other", "/"), null),
                                new SandboxPolicy.Shell(List.of("ls", "rm"), null, null),
                                new SandboxPolicy.Http(
                                        List.of("api.example", "evil.example"), null, null)));

        assertThat(
                        allowed(
                                wider,
                                "write_file",
                                JSON.createObjectNode().put("path", "other/x").put("content", "x")))
                .isFalse();
        assertThat(allowed(wider, "shell", JSON.createObjectNode().put("command", "rm"))).isFalse();
        assertThat(
                        allowed(
                                wider,
                                "http_get",
                                JSON.createObjectNode().put("url", "https://evil.example/")))
                .isFalse();
        // what both allow still works
        assertThat(
                        allowed(
                                wider,
                                "write_file",
                                JSON.createObjectNode()
                                        .put("path", "workspace/x")
                                        .put("content", "x")))
                .isTrue();
    }

    @Test
    void narrowerListsNarrow() {
        Profile narrower =
                profile(
                        new SandboxPolicy(
                                new SandboxPolicy.File(List.of("./workspace/reports"), null),
                                new SandboxPolicy.Shell(List.of("git"), null, null),
                                new SandboxPolicy.Http(List.of(), null, null)));

        assertThat(
                        allowed(
                                narrower,
                                "write_file",
                                JSON.createObjectNode()
                                        .put("path", "workspace/x")
                                        .put("content", "x")))
                .isFalse();
        assertThat(allowed(narrower, "shell", JSON.createObjectNode().put("command", "ls")))
                .isFalse();
        // an empty list allows nothing
        assertThat(
                        allowed(
                                narrower,
                                "http_get",
                                JSON.createObjectNode().put("url", "https://api.example/")))
                .isFalse();
    }

    @Test
    void largerSizeLimitsNeverRaiseTheGlobalOne() {
        Profile larger =
                profile(new SandboxPolicy(new SandboxPolicy.File(null, 1_000_000L), null, null));
        Profile smaller = profile(new SandboxPolicy(new SandboxPolicy.File(null, 10L), null, null));

        String big = "x".repeat(101);
        String mid = "x".repeat(50);
        assertThat(
                        allowed(
                                larger,
                                "write_file",
                                JSON.createObjectNode()
                                        .put("path", "workspace/a")
                                        .put("content", big)))
                .isFalse();
        assertThat(
                        allowed(
                                smaller,
                                "write_file",
                                JSON.createObjectNode()
                                        .put("path", "workspace/a")
                                        .put("content", mid)))
                .isFalse();
        assertThat(
                        allowed(
                                larger,
                                "write_file",
                                JSON.createObjectNode()
                                        .put("path", "workspace/a")
                                        .put("content", mid)))
                .isTrue();
    }

    @Test
    void anUnsetSectionInheritsTheGlobalOne() {
        Profile inherit = profile(null);

        assertThat(allowed(inherit, "shell", JSON.createObjectNode().put("command", "git")))
                .isTrue();
        assertThat(
                        allowed(
                                inherit,
                                "http_get",
                                JSON.createObjectNode().put("url", "https://api.example/")))
                .isTrue();
    }
}
