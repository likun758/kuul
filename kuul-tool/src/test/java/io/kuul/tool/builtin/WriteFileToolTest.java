package io.kuul.tool.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.model.Profile;
import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.tool.BuiltinToolAdapter;
import io.kuul.tool.ToolRegistryImpl;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WriteFileToolTest {

    @TempDir Path tmp;
    private Path base;

    private static final SandboxPolicy GLOBAL =
            new SandboxPolicy(new SandboxPolicy.File(List.of("./workspace"), 100L), null, null);

    @BeforeEach
    void setUp() throws Exception {
        base = Files.createDirectories(tmp.resolve("project"));
    }

    private PipelineFixture fixture(SandboxPolicy global) {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(BuiltinToolAdapter.from(new FileTools(base)));
        return new PipelineFixture(registry, global, base);
    }

    private static Profile profile(SandboxPolicy policy) {
        return PipelineFixture.profile(policy, List.of("write_file"));
    }

    private static String args(String path, String content) {
        return PipelineFixture.JSON
                .createObjectNode()
                .put("path", path)
                .put("content", content)
                .toString();
    }

    @Test
    void writeFileIsAHighRiskBuiltinTool() {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(BuiltinToolAdapter.from(new FileTools(base)));

        ToolSpec spec = registry.find("write_file").orElseThrow().spec();
        assertThat(spec.risk()).isEqualTo(ToolSpec.Risk.HIGH);
    }

    @Test
    void writesInsideTheAllowedRootCreatingDirectories() throws Exception {
        ToolResult r =
                fixture(GLOBAL)
                        .run(
                                profile(null),
                                "write_file",
                                args("workspace/reports/today.md", "# Report"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(Files.readString(base.resolve("workspace/reports/today.md")))
                .isEqualTo("# Report");
    }

    @Test
    void pathOutsideTheAllowedRootIsDenied() {
        PipelineFixture f = fixture(GLOBAL);

        for (String path :
                List.of(
                        "../escape.txt",
                        "workspace/../../escape.txt",
                        "notes.txt",
                        tmp.resolve("escape.txt").toString())) {
            ToolResult r = f.run(profile(null), "write_file", args(path, "x"));
            assertThat(r.status()).as(path).isEqualTo(ToolResult.Status.DENIED);
        }
        assertThat(tmp.resolve("escape.txt")).doesNotExist();
        assertThat(base.resolve("notes.txt")).doesNotExist();
    }

    @Test
    void symlinkInsideTheRootPointingOutsideIsDenied() throws Exception {
        Path outside = Files.createDirectories(tmp.resolve("outside"));
        Files.createDirectories(base.resolve("workspace"));
        Files.createSymbolicLink(base.resolve("workspace/link"), outside);

        ToolResult r =
                fixture(GLOBAL).run(profile(null), "write_file", args("workspace/link/x.txt", "x"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(outside.resolve("x.txt")).doesNotExist();
    }

    @Test
    void profilePolicyNarrowsTheRoot() {
        Profile narrowed =
                profile(
                        new SandboxPolicy(
                                new SandboxPolicy.File(List.of("./workspace/reports"), null),
                                null,
                                null));
        PipelineFixture f = fixture(GLOBAL);

        assertThat(f.run(narrowed, "write_file", args("workspace/other.md", "x")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(narrowed, "write_file", args("workspace/reports/ok.md", "x")).status())
                .isEqualTo(ToolResult.Status.OK);
    }

    @Test
    void contentLargerThanTheLimitIsDenied() {
        ToolResult r =
                fixture(GLOBAL)
                        .run(
                                profile(null),
                                "write_file",
                                args("workspace/big.txt", "x".repeat(101)));

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(r.error()).contains("100");
    }

    @Test
    void noFileSectionInKuulYamlMeansNoFileAccess() {
        ToolResult r =
                fixture(SandboxPolicy.none())
                        .run(profile(null), "write_file", args("workspace/a.txt", "x"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void danglingSymlinkCannotBeWrittenThrough() throws Exception {
        Path outside = Files.createDirectories(tmp.resolve("outside"));
        Files.createDirectories(base.resolve("workspace"));
        Files.createSymbolicLink(base.resolve("workspace/dl"), outside.resolve("new.txt"));
        Files.createSymbolicLink(base.resolve("workspace/ddir"), outside.resolve("missing-dir"));

        PipelineFixture f = fixture(GLOBAL);

        assertThat(f.run(profile(null), "write_file", args("workspace/dl", "x")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(profile(null), "write_file", args("workspace/ddir/a/b.txt", "x")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(outside.resolve("new.txt")).doesNotExist();
        assertThat(outside.resolve("missing-dir")).doesNotExist();
    }

    @Test
    void theKuulWorkspaceIsNeverWritableEvenIfAllowed() throws Exception {
        Files.createDirectories(base.resolve(".kuul/logs/audit"));
        SandboxPolicy wide =
                new SandboxPolicy(new SandboxPolicy.File(List.of("."), null), null, null);
        PipelineFixture f = fixture(wide);

        assertThat(
                        f.run(profile(null), "write_file", args(".kuul/profiles/default.yaml", "x"))
                                .status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(
                        f.run(profile(null), "write_file", args(".kuul/logs/audit/a.jsonl", "x"))
                                .status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(profile(null), "write_file", args("notes.txt", "x")).status())
                .isEqualTo(ToolResult.Status.OK);
    }
}
