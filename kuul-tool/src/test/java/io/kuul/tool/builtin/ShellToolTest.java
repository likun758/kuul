package io.kuul.tool.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.model.Profile;
import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.tool.BuiltinToolAdapter;
import io.kuul.tool.ToolRegistryImpl;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShellToolTest {

    @TempDir Path base;

    private static final SandboxPolicy GLOBAL =
            new SandboxPolicy(
                    new SandboxPolicy.File(List.of("./workspace"), null),
                    new SandboxPolicy.Shell(List.of("echo", "ls", "sleep", "seq"), 2, null),
                    null);

    private PipelineFixture fixture(SandboxPolicy global) {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(BuiltinToolAdapter.from(new ShellTool(global, base)));
        return new PipelineFixture(registry, global, base);
    }

    private static Profile profile(SandboxPolicy policy) {
        return PipelineFixture.profile(policy, List.of("shell"));
    }

    private static String args(String command, String... args) {
        var node = PipelineFixture.JSON.createObjectNode().put("command", command);
        var arr = node.putArray("args");
        for (String a : args) {
            arr.add(a);
        }
        return node.toString();
    }

    @Test
    void shellIsAHighRiskBuiltin() {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(BuiltinToolAdapter.from(new ShellTool(GLOBAL, base)));

        assertThat(registry.find("shell").orElseThrow().spec().risk())
                .isEqualTo(ToolSpec.Risk.HIGH);
    }

    @Test
    void runsAWhitelistedCommandAsAnArgumentArray() {
        ToolResult r = fixture(GLOBAL).run(profile(null), "shell", args("echo", "hello", "world"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(r.content()).contains("exit 0").contains("hello world");
    }

    @Test
    void anArgumentIsPassedLiterallyNotInterpreted() {
        // "*" would be expanded by a shell; as a plain argument echo prints it as is
        ToolResult r = fixture(GLOBAL).run(profile(null), "shell", args("echo", "*"));

        assertThat(r.content()).contains("*");
    }

    @Test
    void metacharactersAreRejectedAnywhere() {
        PipelineFixture f = fixture(GLOBAL);
        List<String> cases =
                List.of(
                        args("ls; rm -rf /"),
                        args("ls", "|", "sh"),
                        args("ls", "$(whoami)"),
                        args("ls", "`whoami`"),
                        args("ls", ">", "/tmp/x"),
                        args("ls", "<", "/etc/passwd"),
                        args("ls", "a && b"),
                        args("ls", "a\nrm -rf /"));
        for (String c : cases) {
            assertThat(f.run(profile(null), "shell", c).status())
                    .as(c)
                    .isEqualTo(ToolResult.Status.DENIED);
        }
        assertThat(f.audit.events()).hasSize(cases.size());
    }

    @Test
    void onlyWhitelistedCommandNamesRun() {
        PipelineFixture f = fixture(GLOBAL);

        assertThat(f.run(profile(null), "shell", args("rm", "-rf", "x")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        // a path to a binary is not the whitelisted name
        assertThat(f.run(profile(null), "shell", args("/bin/ls")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(profile(null), "shell", args("./ls")).status())
                .isEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void profileCanNarrowTheCommandList() {
        Profile narrowed =
                profile(
                        new SandboxPolicy(
                                null, new SandboxPolicy.Shell(List.of("ls"), null, null), null));
        PipelineFixture f = fixture(GLOBAL);

        assertThat(f.run(narrowed, "shell", args("echo", "x")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(narrowed, "shell", args("ls")).status()).isEqualTo(ToolResult.Status.OK);
    }

    @Test
    void noShellSectionMeansNoShell() {
        assertThat(fixture(SandboxPolicy.none()).run(profile(null), "shell", args("ls")).status())
                .isEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void timeoutKillsTheProcess() {
        long start = System.nanoTime();
        ToolResult r = fixture(GLOBAL).run(profile(null), "shell", args("sleep", "10"));
        long tookMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(r.status()).isEqualTo(ToolResult.Status.ERROR);
        assertThat(r.error()).contains("timed out");
        assertThat(tookMs).isLessThan(6000);
    }

    @Test
    void outputIsCutAtSixtyFourKilobytes() {
        ToolResult r = fixture(GLOBAL).run(profile(null), "shell", args("seq", "1", "100000"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(r.content()).contains("…(truncated)");
        assertThat(r.content().length()).isLessThan(64 * 1024 + 200);
    }

    @Test
    void nonZeroExitIsAnErrorWithTheOutput() {
        ToolResult r =
                fixture(GLOBAL).run(profile(null), "shell", args("ls", "definitely-missing-file"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.ERROR);
        assertThat(r.error()).contains("exit");
    }

    private static final SandboxPolicy WITH_FILES =
            new SandboxPolicy(
                    new SandboxPolicy.File(List.of("./workspace"), null),
                    new SandboxPolicy.Shell(
                            List.of("ls", "cat", "git status", "git log", "echo"), 2, null),
                    null);

    @Test
    void anEntryWithASubcommandOnlyAllowsThatSubcommand() throws Exception {
        java.nio.file.Files.createDirectories(base.resolve("workspace"));
        PipelineFixture f = fixture(WITH_FILES);
        Profile p = profile(null);

        assertThat(f.run(p, "shell", args("git", "-c", "alias.x=!sh evil", "x")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(p, "shell", args("git", "push")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(p, "shell", args("git")).status()).isEqualTo(ToolResult.Status.DENIED);
        // git status --short matches "git status" (it may fail: the dir is not a repository)
        assertThat(f.run(p, "shell", args("git", "status", "--short")).status())
                .isNotEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void commandsRunInsideTheFirstAllowedRoot() throws Exception {
        java.nio.file.Files.createDirectories(base.resolve("workspace"));
        java.nio.file.Files.writeString(base.resolve("workspace/notes.txt"), "hello");

        ToolResult r = fixture(WITH_FILES).run(profile(null), "shell", args("cat", "notes.txt"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(r.content()).contains("hello");
    }

    @Test
    void pathArgumentsAreHeldToTheFileSandbox() throws Exception {
        java.nio.file.Files.createDirectories(base.resolve("workspace"));
        java.nio.file.Files.createDirectories(base.resolve(".kuul/profiles"));
        java.nio.file.Files.writeString(base.resolve("secret.txt"), "s");
        java.nio.file.Files.createSymbolicLink(
                base.resolve("workspace/link"), base.resolve("secret.txt"));
        PipelineFixture f = fixture(WITH_FILES);
        Profile p = profile(null);

        for (String bad :
                List.of(
                        "/etc/passwd",
                        "../secret.txt",
                        "../.kuul/profiles/default.yaml",
                        "~/.ssh/id_rsa",
                        "--output=/tmp/x",
                        "-o/etc/x",
                        "-C..",
                        "-f/etc/shadow",
                        "link")) {
            assertThat(f.run(p, "shell", args("cat", bad)).status())
                    .as(bad)
                    .isEqualTo(ToolResult.Status.DENIED);
        }
        // a path inside the root, and an option whose value is inside it, are fine
        assertThat(f.run(p, "shell", args("ls", "--color=never", "sub/../")).status())
                .isEqualTo(ToolResult.Status.DENIED); // ".." is refused even when harmless
        assertThat(f.run(p, "shell", args("echo", "--name=notes")).status())
                .isEqualTo(ToolResult.Status.OK);
    }

    @Test
    void noFileSandboxMeansNoShell() {
        SandboxPolicy shellOnly =
                new SandboxPolicy(null, new SandboxPolicy.Shell(List.of("ls"), 2, null), null);

        assertThat(fixture(shellOnly).run(profile(null), "shell", args("ls")).status())
                .isEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void theProcessGetsNoSecretsFromTheEnvironment() {
        ToolResult r =
                fixture(
                                new SandboxPolicy(
                                        new SandboxPolicy.File(List.of("./workspace"), null),
                                        new SandboxPolicy.Shell(List.of("env"), 2, null),
                                        null))
                        .run(profile(null), "shell", args("env"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        List<String> names = r.content().lines().skip(1).map(l -> l.split("=", 2)[0]).toList();
        assertThat(names).isSubsetOf("PATH", "HOME", "LANG");
    }

    @Test
    void keyValueAndGluedValuesAreCheckedToo() throws Exception {
        java.nio.file.Files.createDirectories(base.resolve("workspace"));
        java.nio.file.Path outside = java.nio.file.Files.createDirectories(base.resolve("outside"));
        java.nio.file.Files.createSymbolicLink(base.resolve("workspace/data"), outside);
        SandboxPolicy withDd =
                new SandboxPolicy(
                        new SandboxPolicy.File(List.of("./workspace"), null),
                        new SandboxPolicy.Shell(List.of("dd", "tar", "echo"), 2, null),
                        null);
        PipelineFixture f = fixture(withDd);
        Profile p = profile(null);

        assertThat(f.run(p, "shell", args("dd", "if=x", "of=" + base.resolve(".kuul/x"))).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(p, "shell", args("dd", "if=/etc/passwd")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(p, "shell", args("tar", "-xf", "a.tar", "-Cdata")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(p, "shell", args("echo", "of=notes")).status())
                .isEqualTo(ToolResult.Status.OK);
    }
}
