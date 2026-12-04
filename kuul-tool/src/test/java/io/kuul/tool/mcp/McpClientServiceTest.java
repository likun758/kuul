package io.kuul.tool.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.CallContext;
import io.kuul.core.audit.AuditEvent;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.audit.Redaction;
import io.kuul.core.model.Profile;
import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.ArgumentValidator;
import io.kuul.core.tool.PolicyDecision;
import io.kuul.core.tool.ToolContext;
import io.kuul.core.tool.ToolExecutor;
import io.kuul.governance.config.McpServersConfig;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.tool.sandbox.SandboxCheckerImpl;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class McpClientServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration WAIT = Duration.ofSeconds(30);

    @TempDir Path tmp;

    private final ToolRegistryImpl registry = new ToolRegistryImpl();
    private McpClientService service;

    @AfterEach
    void stop() {
        if (service != null) {
            service.close();
        }
    }

    private McpClientService start(McpServersConfig.Server... servers) {
        Map<String, McpServersConfig.Server> map =
                java.util.Arrays.stream(servers)
                        .collect(
                                Collectors.toMap(
                                        McpServersConfig.Server::name,
                                        s -> s,
                                        (a, b) -> a,
                                        java.util.LinkedHashMap::new));
        service = new McpClientService(new McpServersConfig(map), registry, Duration.ofSeconds(10));
        service.start();
        return service;
    }

    private static ToolResult run(ToolRegistryImpl registry, String tool, String args) {
        ToolExecutor executor =
                new ToolExecutor(
                        registry,
                        (p, t) -> PolicyDecision.allow(),
                        ArgumentValidator.acceptAll(),
                        new SandboxCheckerImpl(SandboxPolicy.none(), Path.of(".")),
                        new InMemoryToolInvocationRecorder(),
                        new InMemoryAuditSink(),
                        Redaction.none(),
                        new ToolExecutor.Limits(Duration.ofSeconds(20), 64 * 1024));
        Profile p =
                new Profile(
                        "p",
                        null,
                        new Profile.ProviderRef("x", null),
                        List.of(tool),
                        null,
                        null,
                        null,
                        null,
                        null);
        return executor.execute(
                ToolCall.of("c1", tool, JSON.readTree(args)),
                new ToolContext(p, new CallContext("t", "s", "p", "a", "a")));
    }

    @Test
    void legacyProtocolTalksToTheLegacyServer() throws Exception {
        start(TestServers.legacy("legacy", McpServersConfig.Protocol.LEGACY, null));

        assertThat(service.awaitConnected("legacy", WAIT)).isTrue();
        assertThat(service.protocol("legacy")).contains("2025-11-25");
        assertThat(registry.all())
                .extracting(ToolSpec::name)
                .contains("legacy.list_pull_requests", "legacy.post_message");
        ToolResult r = run(registry, "legacy.list_pull_requests", "{}");
        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(r.content()).contains("[legacy] PR #12");
    }

    @Test
    void modernProtocolTalksToTheModernServer() throws Exception {
        Path out = tmp.resolve("posted.txt");
        start(TestServers.modern("modern", McpServersConfig.Protocol.MODERN, out));

        assertThat(service.awaitConnected("modern", WAIT)).isTrue();
        assertThat(service.protocol("modern")).contains("2026-07-28");
        assertThat(run(registry, "modern.list_pull_requests", "{}").content())
                .contains("[modern] PR #12");
        ToolResult posted =
                run(registry, "modern.post_message", "{\"channel\":\"#dev\",\"text\":\"digest\"}");
        assertThat(posted.content()).contains("posted to #dev");
        assertThat(Files.readString(out)).isEqualTo("#dev: digest\n");
    }

    @Test
    void autoUsesModernFirstAndFallsBackToLegacy() throws Exception {
        start(
                TestServers.modern("m", McpServersConfig.Protocol.AUTO, null),
                TestServers.legacy("l", McpServersConfig.Protocol.AUTO, null));

        assertThat(service.awaitConnected("m", WAIT)).isTrue();
        assertThat(service.awaitConnected("l", WAIT)).isTrue();
        assertThat(service.protocol("m")).contains("2026-07-28");
        assertThat(service.protocol("l")).contains("2025-11-25");
        assertThat(run(registry, "l.list_pull_requests", "{}").content()).contains("[legacy]");
    }

    @Test
    void unmarkedToolsAreHighAndReadOnlyToolsLow() throws Exception {
        start(TestServers.legacy("srv", McpServersConfig.Protocol.LEGACY, null));
        assertThat(service.awaitConnected("srv", WAIT)).isTrue();

        assertThat(registry.find("srv.post_message").orElseThrow().spec().risk())
                .isEqualTo(ToolSpec.Risk.HIGH);
        assertThat(registry.find("srv.list_pull_requests").orElseThrow().spec())
                .satisfies(s -> {
                    assertThat(s.risk()).isEqualTo(ToolSpec.Risk.LOW);
                    assertThat(s.source()).isEqualTo(ToolSpec.Source.MCP);
                });
    }

    @Test
    void configuredRiskOverridesTheServersHint() throws Exception {
        McpServersConfig.Server base =
                TestServers.modern("cfg", McpServersConfig.Protocol.MODERN, null);
        start(
                new McpServersConfig.Server(
                        base.name(),
                        base.transport(),
                        base.protocol(),
                        base.command(),
                        base.args(),
                        base.env(),
                        null,
                        null,
                        Map.of(
                                "list_pull_requests",
                                ToolSpec.Risk.HIGH,
                                "post_message",
                                ToolSpec.Risk.LOW)));
        assertThat(service.awaitConnected("cfg", WAIT)).isTrue();

        assertThat(registry.find("cfg.list_pull_requests").orElseThrow().spec().risk())
                .isEqualTo(ToolSpec.Risk.HIGH);
        assertThat(registry.find("cfg.post_message").orElseThrow().spec().risk())
                .isEqualTo(ToolSpec.Risk.LOW);
    }

    @Test
    void serversDoNotInheritKuulsEnvironment() throws Exception {
        // surefire sets KUUL_TEST_SENTINEL for this JVM; neither server process may see it
        assertThat(System.getenv("KUUL_TEST_SENTINEL")).isNotNull();
        start(
                TestServers.legacy("le", McpServersConfig.Protocol.LEGACY, null),
                TestServers.modern("me", McpServersConfig.Protocol.MODERN, null));
        assertThat(service.awaitConnected("le", WAIT)).isTrue();
        assertThat(service.awaitConnected("me", WAIT)).isTrue();

        assertThat(run(registry, "le.list_pull_requests", "{}").content())
                .doesNotContain("env leaked");
        assertThat(run(registry, "me.list_pull_requests", "{}").content())
                .doesNotContain("env leaked");
    }

    @Test
    void aServerDownAtStartupDoesNotBlockAndIsRetried() throws Exception {
        Path launcher = tmp.resolve("start-server.sh");
        McpServersConfig.Server late =
                new McpServersConfig.Server(
                        "late",
                        McpServersConfig.Transport.STDIO,
                        McpServersConfig.Protocol.LEGACY,
                        launcher.toString(),
                        List.of(),
                        Map.of(),
                        null,
                        null,
                        Map.of());

        long start = System.nanoTime();
        start(late);
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(1000);
        assertThat(service.protocol("late")).isEmpty();
        assertThat(run(registry, "late.list_pull_requests", "{}").status())
                .isEqualTo(ToolResult.Status.NOT_FOUND);

        // the server becomes available later: the background retry picks it up
        String cmd =
                "#!/bin/sh\nexec '"
                        + TestServers.java()
                        + "' -cp '"
                        + System.getProperty("java.class.path")
                        + "' "
                        + io.kuul.tool.mcp.testserver.LegacyTestServer.class.getName()
                        + "\n";
        Files.writeString(launcher, cmd);
        Files.setPosixFilePermissions(launcher, PosixFilePermissions.fromString("rwx------"));

        assertThat(service.awaitConnected("late", WAIT)).isTrue();
        assertThat(run(registry, "late.list_pull_requests", "{}").content()).contains("PR #12");
    }

    @Test
    void callsAreAuditedLikeAnyOtherTool() throws Exception {
        start(TestServers.legacy("srv", McpServersConfig.Protocol.LEGACY, null));
        assertThat(service.awaitConnected("srv", WAIT)).isTrue();
        InMemoryAuditSink audit = new InMemoryAuditSink();
        ToolExecutor executor =
                new ToolExecutor(
                        registry,
                        (p, t) -> PolicyDecision.deny("not granted"),
                        ArgumentValidator.acceptAll(),
                        new SandboxCheckerImpl(SandboxPolicy.none(), Path.of(".")),
                        new InMemoryToolInvocationRecorder(),
                        audit,
                        Redaction.none(),
                        new ToolExecutor.Limits(Duration.ofSeconds(20), 64 * 1024));
        Profile p =
                new Profile(
                        "p",
                        null,
                        new Profile.ProviderRef("x", null),
                        List.of(),
                        null,
                        null,
                        null,
                        null,
                        null);

        ToolResult r =
                executor.execute(
                        ToolCall.of("c1", "srv.post_message", JSON.readTree("{}")),
                        new ToolContext(p, new CallContext("t", "s", "p", "a", "a")));

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(audit.events())
                .extracting(AuditEvent::action)
                .containsExactly(AuditEvent.Action.POLICY_DENIED);
    }

    private static McpServersConfig.Server http(
            String name, McpServersConfig.Protocol protocol, String url) {
        return new McpServersConfig.Server(
                name,
                McpServersConfig.Transport.HTTP,
                protocol,
                null,
                null,
                null,
                url,
                Map.of("X-Kuul-Test", "1"),
                Map.of());
    }

    @Test
    void httpTransportReachesTheLegacyServer() throws Exception {
        try (io.kuul.tool.mcp.testserver.HttpTestServer server =
                io.kuul.tool.mcp.testserver.HttpTestServer.legacy(tmp.resolve("tomcat-l"))) {
            start(http("lh", McpServersConfig.Protocol.LEGACY, server.url()));

            assertThat(service.awaitConnected("lh", WAIT)).isTrue();
            assertThat(run(registry, "lh.list_pull_requests", "{}").content())
                    .contains("[legacy] PR #12");
        }
    }

    @Test
    void httpTransportReachesTheModernServer() throws Exception {
        try (io.kuul.tool.mcp.testserver.HttpTestServer server =
                io.kuul.tool.mcp.testserver.HttpTestServer.modern(tmp.resolve("tomcat-m"))) {
            start(http("mh", McpServersConfig.Protocol.AUTO, server.url()));

            assertThat(service.awaitConnected("mh", WAIT)).isTrue();
            assertThat(service.protocol("mh")).contains("2026-07-28");
            assertThat(run(registry, "mh.list_pull_requests", "{}").content())
                    .contains("[modern] PR #12");
        }
    }

    @Test
    void autoOverHttpFallsBackToTheLegacyServer() throws Exception {
        try (io.kuul.tool.mcp.testserver.HttpTestServer server =
                io.kuul.tool.mcp.testserver.HttpTestServer.legacy(tmp.resolve("tomcat-a"))) {
            start(http("ah", McpServersConfig.Protocol.AUTO, server.url()));

            assertThat(service.awaitConnected("ah", WAIT)).isTrue();
            assertThat(service.protocol("ah")).contains("2025-11-25");
        }
    }
}
