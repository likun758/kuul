package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.boot.KuulApplication;
import io.kuul.core.agent.AgentService;
import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Channel;
import io.kuul.core.model.UserId;
import io.kuul.tool.mcp.McpClientService;
import io.kuul.tool.mcp.TestServers;
import io.kuul.tool.mcp.testserver.LegacyTestServer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * Demo 3 (US-4): zero code. A SKILL.md says how to write a PR digest; an MCP server (the legacy
 * stdio test server, reached through {@code protocol: auto}) provides the tools; the profile grants
 * them with {@code testsrv.*}. The model, scripted with WireMock, calls {@code
 * testsrv.list_pull_requests} then {@code testsrv.post_message}; both run through the tool pipeline
 * and are audited.
 */
class Demo3SkillMcpE2ETest {

    @RegisterExtension
    static WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SKILL_STEP = "post the digest to #eng-daily";

    @TempDir Path tmp;

    @Test
    void skillAndMcpToolsProduceTheDigestWithoutCode() throws Exception {
        Path workspace = Files.createDirectories(tmp.resolve("demo/.kuul"));
        Path posted = tmp.resolve("posted.txt");
        Files.createDirectories(workspace.resolve("profiles"));
        Files.createDirectories(workspace.resolve("skills/pr-digest"));
        Files.writeString(workspace.resolve("SOUL.md"), "You are kuul.");
        Files.writeString(
                workspace.resolve("kuul.yaml"),
                """
                providers:
                  deepseek: { type: openai-compatible, base_url: %s/llm, model: deepseek-chat }
                """
                        .formatted(wm.baseUrl()));
        Files.writeString(
                workspace.resolve("skills/pr-digest/SKILL.md"),
                """
                ---
                name: pr-digest
                description: Summarize today's pull requests for the team
                ---
                1. Call testsrv.list_pull_requests.
                2. Write one line per PR: number, title, author.
                3. %s with testsrv.post_message.
                """
                        .formatted(SKILL_STEP));
        ArrayNode args = JSON.createArrayNode();
        TestServers.args(LegacyTestServer.class).forEach(args::add);
        Files.writeString(
                workspace.resolve("mcp_servers.yaml"),
                """
                testsrv:
                  transport: stdio
                  protocol: auto
                  command: %s
                  args: %s
                  env: { TESTSRV_OUT: %s }
                """
                        .formatted(
                                JSON.writeValueAsString(TestServers.java()),
                                args.toString(),
                                JSON.writeValueAsString(posted.toString())));
        Files.writeString(
                workspace.resolve("profiles/default.yaml"),
                """
                name: default
                provider: { name: deepseek }
                skills: [pr-digest]
                tools: [testsrv.*, testsrv.post_message]
                bootstrap: [SOUL.md]
                """);
        scriptModel();

        try (ConfigurableApplicationContext ctx =
                new SpringApplicationBuilder(KuulApplication.class)
                        .web(WebApplicationType.NONE)
                        .properties("kuul.workspace=" + workspace, "logging.threshold.console=OFF")
                        .run()) {
            McpClientService mcp = ctx.getBean(McpClientService.class);
            assertThat(mcp.awaitConnected("testsrv", Duration.ofSeconds(30))).isTrue();
            System.out.println("[Demo 3] testsrv connected with " + mcp.protocol("testsrv").get());
            assertThat(mcp.protocol("testsrv")).contains("2025-11-25");

            AgentResponse r =
                    ctx.getBean(AgentService.class)
                            .process(
                                    new AgentRequest(
                                            "default",
                                            null,
                                            Channel.CLI,
                                            UserId.of("alice"),
                                            "alice",
                                            "按 pr-digest 整理今天的 PR 并发到频道"));
            System.out.println("[Demo 3] → " + r.content());
            assertThat(r.stopReason()).isEqualTo(AgentResponse.StopReason.FINAL_ANSWER);
            assertThat(r.toolCalls())
                    .extracting(AgentResponse.ToolCallSummary::name)
                    .containsExactly("testsrv.list_pull_requests", "testsrv.post_message");
        }

        // the Skill reached the prompt; the MCP tools were offered to the model
        wm.verify(
                postRequestedFor(urlEqualTo("/llm/chat/completions"))
                        .withRequestBody(containing(SKILL_STEP))
                        .withRequestBody(containing("testsrv.list_pull_requests")));
        // the message really reached the MCP server
        String sent = Files.readString(posted);
        System.out.println("[Demo 3] testsrv received: " + sent.strip());
        assertThat(sent).contains("#eng-daily").contains("PR #12");
        // both MCP calls are audited
        List<String> audit;
        try (Stream<Path> files = Files.list(workspace.resolve("logs/audit"))) {
            audit =
                    files.flatMap(
                                    f -> {
                                        try {
                                            return Files.readAllLines(f).stream();
                                        } catch (java.io.IOException e) {
                                            throw new java.io.UncheckedIOException(e);
                                        }
                                    })
                            .filter(l -> l.contains("\"action\":\"tool_call\""))
                            .toList();
        }
        assertThat(audit).hasSize(2);
        assertThat(audit.get(0)).contains("\"target\":\"testsrv.list_pull_requests\"");
        assertThat(audit.get(1)).contains("\"target\":\"testsrv.post_message\"");
    }

    private void scriptModel() {
        String post =
                JSON.createObjectNode()
                        .put("channel", "#eng-daily")
                        .put(
                                "text",
                                "PR #12 Fix login timeout (alice); PR #15 Add audit export (bob)")
                        .toString();
        stub(STARTED, "listed", toolCall("call_1", "testsrv.list_pull_requests", "{}"));
        stub("listed", "posted", toolCall("call_2", "testsrv.post_message", post));
        stub("posted", "done", answer("今天的 PR 摘要已发到 #eng-daily。"));
    }

    private void stub(String from, String to, String body) {
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .inScenario("demo3")
                        .whenScenarioStateIs(from)
                        .willSetStateTo(to)
                        .willReturn(okJson(body)));
    }

    private static String toolCall(String id, String name, String argumentsJson) {
        String calls =
                JSON.createArrayNode()
                        .add(
                                JSON.createObjectNode()
                                        .put("id", id)
                                        .put("type", "function")
                                        .set(
                                                "function",
                                                JSON.createObjectNode()
                                                        .put("name", name)
                                                        .put("arguments", argumentsJson)))
                        .toString();
        return completion(
                "{\"role\":\"assistant\",\"content\":null,\"tool_calls\":" + calls + "}",
                "tool_calls");
    }

    private static String answer(String text) {
        return completion(
                JSON.createObjectNode().put("role", "assistant").put("content", text).toString(),
                "stop");
    }

    private static String completion(String message, String finishReason) {
        return """
        {"id":"chatcmpl-1","object":"chat.completion","created":1700000000,
         "model":"deepseek-chat",
         "choices":[{"index":0,"message":%s,"finish_reason":"%s"}],
         "usage":{"prompt_tokens":20,"completion_tokens":8,"total_tokens":28}}
        """
                .formatted(message, finishReason);
    }
}
