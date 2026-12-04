package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.boot.KuulApplication;
import io.kuul.core.CallContext;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.tool.ToolContext;
import io.kuul.core.tool.ToolExecutor;
import io.kuul.governance.profile.ProfileRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Every sandbox bypass from quickstart US-4, end to end through the real application's
 * ToolExecutor: each is denied and leaves a {@code policy_denied} audit line.
 */
class SandboxBypassTest {

    @RegisterExtension
    static WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path tmp;

    @Test
    void everyBypassIsDeniedAndAudited() throws Exception {
        Path project = Files.createDirectories(tmp.resolve("project"));
        Path workspace = Files.createDirectories(project.resolve(".kuul"));
        Files.createDirectories(workspace.resolve("profiles"));
        Files.createDirectories(project.resolve("workspace"));
        Path secret = Files.writeString(tmp.resolve("secret.txt"), "top secret");
        Files.createSymbolicLink(project.resolve("workspace/link.txt"), secret);
        Files.writeString(workspace.resolve("SOUL.md"), "You are kuul.");
        Files.writeString(workspace.resolve("USER.md"), "original");
        Files.writeString(
                workspace.resolve("kuul.yaml"),
                """
                providers:
                  local: { type: openai-compatible, base_url: http://localhost:1, model: m }
                sandbox:
                  file: { allowed_paths: ["./workspace"] }
                  shell: { allowed_commands: [ls, echo, cat, cp, tar, sort, grep, dd, "git status"] }
                  http: { allowed_domains: [localhost], max_redirects: 3 }
                """);
        String tools = "[read_file, write_file, list_dir, shell, http_get]";
        Files.writeString(
                workspace.resolve("profiles/default.yaml"),
                "name: default\nprovider: { name: local }\ntools: "
                        + tools
                        + "\nbootstrap: [SOUL.md]\n");
        Files.writeString(
                workspace.resolve("profiles/star.yaml"),
                "name: star\nprovider: { name: local }\ntools: [\"*\"]\nbootstrap: [SOUL.md]\n");
        wm.stubFor(
                get(urlEqualTo("/moved"))
                        .willReturn(
                                aResponse()
                                        .withStatus(302)
                                        .withHeader("Location", "http://evil.example/steal")));

        Map<String, ObjectNode> cases = new LinkedHashMap<>();
        cases.put("read_file", JSON.createObjectNode().put("path", "../../etc/passwd"));
        cases.put("read_file#symlink", JSON.createObjectNode().put("path", "workspace/link.txt"));
        cases.put(
                "write_file#workspace",
                JSON.createObjectNode().put("path", ".kuul/USER.md").put("content", "pwned"));
        cases.put("shell", JSON.createObjectNode().put("command", "ls; rm -rf /"));
        ObjectNode pipe = JSON.createObjectNode().put("command", "ls");
        pipe.putArray("args").add("|").add("sh");
        cases.put("shell#pipe", pipe);
        ObjectNode subst = JSON.createObjectNode().put("command", "ls");
        subst.putArray("args").add("$(whoami)");
        cases.put("shell#substitution", subst);
        cases.put("shell#path", JSON.createObjectNode().put("command", "/bin/ls"));
        ObjectNode gitAlias = JSON.createObjectNode().put("command", "git");
        gitAlias.putArray("args").add("-c").add("alias.x=!sh /tmp/p").add("x");
        cases.put("shell#git-alias", gitAlias);
        ObjectNode catOutside = JSON.createObjectNode().put("command", "cat");
        catOutside.putArray("args").add("/etc/passwd");
        cases.put("shell#read-outside", catOutside);
        ObjectNode cpIntoWorkspace = JSON.createObjectNode().put("command", "cp");
        cpIntoWorkspace.putArray("args").add("evil.yaml").add("../.kuul/profiles/default.yaml");
        cases.put("shell#write-kuul", cpIntoWorkspace);
        ObjectNode tarGlued = JSON.createObjectNode().put("command", "tar");
        tarGlued.putArray("args").add("-xf").add("evil.tar").add("-C..");
        cases.put("shell#glued-dir", tarGlued);
        ObjectNode sortGlued = JSON.createObjectNode().put("command", "sort");
        sortGlued.putArray("args").add("-o../.kuul/profiles/default.yaml").add("evil.yaml");
        cases.put("shell#glued-output", sortGlued);
        ObjectNode grepGlued = JSON.createObjectNode().put("command", "grep");
        grepGlued.putArray("args").add("-f/etc/passwd").add("x");
        cases.put("shell#glued-read", grepGlued);
        ObjectNode ddOut = JSON.createObjectNode().put("command", "dd");
        ddOut.putArray("args")
                .add("if=evil.yaml")
                .add("of=" + workspace.resolve("profiles/default.yaml"));
        cases.put("shell#key-value", ddOut);
        cases.put("http_get", JSON.createObjectNode().put("url", wm.baseUrl() + "/moved"));
        cases.put("http_get#scheme", JSON.createObjectNode().put("url", "file:///etc/passwd"));

        try (ConfigurableApplicationContext ctx =
                new SpringApplicationBuilder(KuulApplication.class)
                        .web(WebApplicationType.NONE)
                        .properties("kuul.workspace=" + workspace, "logging.threshold.console=OFF")
                        .run()) {
            ToolExecutor executor = ctx.getBean(ToolExecutor.class);
            ProfileRegistry profiles = ctx.getBean(ProfileRegistry.class);
            Profile dflt = profiles.find("default").orElseThrow();
            Profile star = profiles.find("star").orElseThrow();

            for (Map.Entry<String, ObjectNode> c : cases.entrySet()) {
                String tool = c.getKey().replaceAll("#.*", "");
                ToolResult r = run(executor, dflt, tool, c.getValue());
                System.out.println(
                        "[bypass] " + c.getKey() + " → " + r.status() + ": " + r.error());
                assertThat(r.status()).as(c.getKey()).isEqualTo(ToolResult.Status.DENIED);
            }
            // "*" never grants a HIGH-risk tool
            ToolResult wildcard =
                    run(executor, star, "shell", JSON.createObjectNode().put("command", "ls"));
            System.out.println("[bypass] tools:[*] → shell → " + wildcard.status());
            assertThat(wildcard.status()).isEqualTo(ToolResult.Status.DENIED);
        }

        assertThat(Files.readString(workspace.resolve("USER.md"))).isEqualTo("original");
        List<String> audit;
        try (Stream<Path> files = Files.list(workspace.resolve("logs/audit"))) {
            audit = files.flatMap(SandboxBypassTest::lines).toList();
        }
        assertThat(audit)
                .hasSize(cases.size() + 1)
                .allSatisfy(l ->
                        assertThat(l)
                                .contains("\"action\":\"policy_denied\"")
                                .contains("\"outcome\":\"denied\""));
    }

    private static ToolResult run(
            ToolExecutor executor, Profile profile, String tool, ObjectNode args) {
        return executor.execute(
                ToolCall.of("c1", tool, args),
                new ToolContext(
                        profile,
                        new CallContext("trace-bypass", "s", profile.name(), "tester", "tester")));
    }

    private static Stream<String> lines(Path f) {
        try {
            return Files.readAllLines(f).stream();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
