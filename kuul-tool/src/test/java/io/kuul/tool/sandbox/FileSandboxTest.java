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
import tools.jackson.databind.json.JsonMapper;

class FileSandboxTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path tmp;
    private Path base;
    private SandboxCheckerImpl checker;

    private static final SandboxPolicy GLOBAL =
            new SandboxPolicy(new SandboxPolicy.File(List.of("./workspace"), 10L), null, null);

    private static final Profile PROFILE =
            new Profile(
                    "p",
                    null,
                    new Profile.ProviderRef("x", null),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);

    @BeforeEach
    void setUp() throws Exception {
        base = Files.createDirectories(tmp.resolve("project"));
        Files.createDirectories(base.resolve("workspace"));
        checker = new SandboxCheckerImpl(GLOBAL, base);
    }

    private boolean allowed(String tool, String path) {
        ToolSpec spec =
                new ToolSpec(
                        tool, "", JSON.readTree("{}"), ToolSpec.Risk.LOW, ToolSpec.Source.BUILTIN);
        return checker.check(PROFILE, spec, JSON.createObjectNode().put("path", path)).allowed();
    }

    @Test
    void traversalIsDenied() {
        assertThat(allowed("read_file", "../../etc/passwd")).isFalse();
        assertThat(allowed("read_file", "workspace/../../etc/passwd")).isFalse();
        assertThat(allowed("list_dir", "/etc")).isFalse();
    }

    @Test
    void symlinkPointingOutsideIsDenied() throws Exception {
        Path secret = Files.writeString(tmp.resolve("secret.txt"), "s");
        Files.createSymbolicLink(base.resolve("workspace/link.txt"), secret);

        assertThat(allowed("read_file", "workspace/link.txt")).isFalse();
    }

    @Test
    void fileOverTheSizeLimitIsDeniedForReading() throws Exception {
        Files.writeString(base.resolve("workspace/small.txt"), "123");
        Files.writeString(base.resolve("workspace/big.txt"), "x".repeat(11));

        assertThat(allowed("read_file", "workspace/small.txt")).isTrue();
        assertThat(allowed("read_file", "workspace/big.txt")).isFalse();
    }

    @Test
    void nonExistentParentIsResolvedSafely() {
        assertThat(allowed("write_file", "workspace/a/b/c.txt")).isTrue();
        assertThat(allowed("write_file", "workspace/a/../../../x.txt")).isFalse();
    }

    @Test
    void unknownBuiltinToolsHaveNoSandboxRuleAndAreDenied() {
        assertThat(allowed("delete_everything", "workspace")).isFalse();
        assertThat(allowed("save_memory", "ignored")).isTrue();
    }
}
