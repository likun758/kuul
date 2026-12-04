package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.boot.KuulApplication;
import io.kuul.cli.KuulCommand;
import io.kuul.core.agent.AgentService;
import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Channel;
import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import io.kuul.core.model.UserId;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Demo 1 (US-2): "check today's weather in Beijing and save it as a daily report". The model and
 * the weather API are WireMock; everything else is the real application: CLI → AgentService → ReAct
 * loop → ToolExecutor (policy, schema, sandbox) → http_get / write_file → JSONL audit.
 */
class Demo1WeatherReportE2ETest {

    @RegisterExtension
    static WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String KEY = "sk-demo1-key-5c1e";
    private static final String ASK = "查今天北京天气，写成日报保存到 workspace/reports/today.md";
    private static final String WEATHER = "Beijing: sunny, 21°C, light breeze";
    private static final String REPORT_PATH = "workspace/reports/today.md";

    @TempDir Path tmp;
    private Path project;
    private Path workspace;

    @BeforeEach
    void setUp() throws Exception {
        project = Files.createDirectories(tmp.resolve("demo"));
        workspace = Files.createDirectories(project.resolve(".kuul"));
        Files.createDirectories(workspace.resolve("profiles"));
        Files.writeString(workspace.resolve("llm.key"), KEY + "\n");
        Files.writeString(
                workspace.resolve("kuul.yaml"),
                """
                providers:
                  deepseek:
                    type: openai-compatible
                    base_url: %s/llm
                    api_key: ${file:llm.key}
                    model: deepseek-chat
                sandbox:
                  file:
                    allowed_paths: [./workspace]
                  http:
                    allowed_domains: [localhost]
                agent:
                  deadline: 30s
                  tool_timeout: 10s
                """
                        .formatted(wm.baseUrl()));
        Files.writeString(workspace.resolve("SOUL.md"), "You are kuul, a reporting assistant.");
        Files.writeString(workspace.resolve("AGENTS.md"), "Write reports in Markdown.");
        Files.writeString(workspace.resolve("USER.md"), "The user reads Chinese and English.");
        wm.stubFor(get(urlEqualTo("/weather/beijing")).willReturn(ok(WEATHER)));
    }

    private void profile(String tools) throws Exception {
        Files.writeString(
                workspace.resolve("profiles/default.yaml"),
                """
                name: default
                provider: { name: deepseek, temperature: 0.2 }
                tools: %s
                policy:
                  file: { allowed_paths: [./workspace/reports] }
                channels: [cli]
                bootstrap: [AGENTS.md, SOUL.md, USER.md]
                """
                        .formatted(tools));
    }

    /** The model: fetch the weather, write the report, then answer. */
    private void scriptModel(String finalAnswer) {
        String weatherUrl = wm.baseUrl() + "/weather/beijing";
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .inScenario("demo1")
                        .whenScenarioStateIs(STARTED)
                        .willSetStateTo("fetched")
                        .willReturn(
                                okJson(
                                        toolCall(
                                                "call_1",
                                                "http_get",
                                                JSON.createObjectNode()
                                                        .put("url", weatherUrl)
                                                        .toString()))));
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .inScenario("demo1")
                        .whenScenarioStateIs("fetched")
                        .willSetStateTo("written")
                        .willReturn(
                                okJson(
                                        toolCall(
                                                "call_2",
                                                "write_file",
                                                JSON.createObjectNode()
                                                        .put("path", REPORT_PATH)
                                                        .put(
                                                                "content",
                                                                "# 日报\n\n今日天气：" + WEATHER + "\n")
                                                        .toString()))));
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .inScenario("demo1")
                        .whenScenarioStateIs("written")
                        .willReturn(okJson(answer(finalAnswer))));
    }

    private int chat(StringWriter out, StringWriter err) {
        return KuulCommand.execute(
                new PrintWriter(out, true),
                new PrintWriter(err, true),
                "--workspace",
                workspace.toString(),
                "chat",
                "--message",
                ASK);
    }

    @Test
    void chatFetchesTheWeatherAndWritesTheReport() throws Exception {
        profile("[http_get, write_file]");
        scriptModel("日报已保存到 workspace/reports/today.md");
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int code = chat(out, err);

        System.out.println("[Demo 1] kuul chat --message → " + out.toString().strip());
        assertThat(code).as("stderr: " + err).isZero();
        assertThat(out.toString().strip()).isEqualTo("日报已保存到 workspace/reports/today.md");

        // the report exists and carries the weather
        Path report = project.resolve(REPORT_PATH);
        assertThat(report).isRegularFile();
        System.out.println("[Demo 1] " + REPORT_PATH + ":\n" + Files.readString(report));
        assertThat(Files.readString(report)).contains(WEATHER);
        wm.verify(1, getRequestedFor(urlEqualTo("/weather/beijing")));

        // tool output went back to the model fenced as untrusted data
        wm.verify(
                postRequestedFor(urlEqualTo("/llm/chat/completions"))
                        .withRequestBody(containing("<<<TOOL_OUTPUT name=http_get status=OK>>>"))
                        .withRequestBody(containing("sunny")));

        // audit: 3 llm_call + 2 tool_call, one trace id, the CLI user as actor, no key
        List<JsonNode> audit = auditLines();
        System.out.println("[Demo 1] audit:");
        audit.forEach(a -> System.out.println("  " + a));
        assertThat(audit)
                .extracting(a -> a.path("action").asString())
                .containsExactly("llm_call", "tool_call", "llm_call", "tool_call", "llm_call");
        String traceId = audit.get(0).path("trace_id").asString();
        assertThat(traceId).isNotBlank();
        assertThat(audit)
                .allSatisfy(a -> {
                    assertThat(a.path("trace_id").asString()).isEqualTo(traceId);
                    assertThat(a.path("outcome").asString()).isEqualTo("ok");
                    assertThat(a.path("profile").asString()).isEqualTo("default");
                    assertThat(a.path("actor").asString())
                            .isEqualTo(System.getProperty("user.name"));
                    assertThat(a.toString()).doesNotContain(KEY);
                });
        assertThat(audit.get(1).path("target").asString()).isEqualTo("http_get");
        assertThat(audit.get(3).path("target").asString()).isEqualTo("write_file");

        // application log lines of the run carry the same trace id (FR-014)
        String log = appLog();
        assertThat(log).contains("\"trace_id\":\"" + traceId + "\"").doesNotContain(KEY);
        assertThat(log.lines().filter(l -> l.contains("tool call ")).toList())
                .hasSize(2)
                .allSatisfy(l -> assertThat(l).contains(traceId));
    }

    @Test
    void withoutTheWriteFileGrantTheWriteIsDeniedAndAudited() throws Exception {
        profile("[http_get]");
        scriptModel("抱歉，我没有写文件的权限，今天北京晴，21°C。");
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int code = chat(out, err);

        System.out.println("[Demo 1 negative] → " + out.toString().strip());
        assertThat(code).as("stderr: " + err).isZero();
        assertThat(out.toString()).contains("没有写文件的权限");
        assertThat(project.resolve(REPORT_PATH)).doesNotExist();

        // the model was told it was denied, and never saw write_file as an available tool
        wm.verify(
                postRequestedFor(urlEqualTo("/llm/chat/completions"))
                        .withRequestBody(containing("status=DENIED")));
        assertThat(wm.findAll(postRequestedFor(urlEqualTo("/llm/chat/completions"))))
                .allSatisfy(r ->
                        assertThat(r.getBodyAsString())
                                .doesNotContain("\"name\":\"write_file\",\"description\""));

        List<JsonNode> audit = auditLines();
        System.out.println("[Demo 1 negative] audit:");
        audit.forEach(a -> System.out.println("  " + a));
        assertThat(audit)
                .extracting(a -> a.path("action").asString())
                .containsExactly("llm_call", "tool_call", "llm_call", "policy_denied", "llm_call");
        JsonNode denied = audit.get(3);
        assertThat(denied.path("target").asString()).isEqualTo("write_file");
        assertThat(denied.path("outcome").asString()).isEqualTo("denied");
    }

    @Test
    void theSessionKeepsTheFullCallChain() throws Exception {
        profile("[http_get, write_file]");
        scriptModel("done");

        try (ConfigurableApplicationContext ctx =
                new SpringApplicationBuilder(KuulApplication.class)
                        .web(WebApplicationType.NONE)
                        .properties("kuul.workspace=" + workspace, "logging.threshold.console=OFF")
                        .run()) {
            UserId user = UserId.of("alice");
            AgentResponse r =
                    ctx.getBean(AgentService.class)
                            .process(
                                    new AgentRequest(
                                            "default", null, Channel.CLI, user, "alice", ASK));

            assertThat(r.stopReason()).isEqualTo(AgentResponse.StopReason.FINAL_ANSWER);
            assertThat(r.iterations()).isEqualTo(3);
            Session session =
                    ctx.getBean(io.kuul.core.session.SessionStore.class)
                            .findActive(Channel.CLI, user, "default")
                            .orElseThrow();
            assertThat(session.messages())
                    .extracting(Message::role)
                    .containsExactly(
                            Message.Role.USER,
                            Message.Role.ASSISTANT,
                            Message.Role.TOOL,
                            Message.Role.ASSISTANT,
                            Message.Role.TOOL,
                            Message.Role.ASSISTANT);
            assertThat(session.messages().get(2).toolCallId()).isEqualTo("call_1");
            assertThat(session.messages().get(4).toolCallId()).isEqualTo("call_2");
            // tool_invocations rows really landed in SQLite
            List<java.util.Map<String, Object>> calls =
                    ctx.getBean(io.kuul.storage.KuulDatabase.class)
                            .jdbc()
                            .sql(
                                    "select * from tool_invocations where trace_id = ?"
                                            + " order by rowid")
                            .param(r.traceId())
                            .query()
                            .listOfRows();
            assertThat(calls)
                    .extracting(c -> c.get("tool_name"))
                    .containsExactly("http_get", "write_file");
            assertThat(calls)
                    .allSatisfy(c -> {
                        assertThat(c.get("session_id")).isEqualTo(session.sessionId());
                        assertThat(c.get("status")).isEqualTo("completed");
                    });
        }
    }

    private List<JsonNode> auditLines() throws Exception {
        List<JsonNode> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(workspace.resolve("logs/audit"))) {
            for (Path f : files.sorted().toList()) {
                for (String line : Files.readAllLines(f)) {
                    out.add(JSON.readTree(line));
                }
            }
        }
        return out;
    }

    private String appLog() throws Exception {
        StringBuilder sb = new StringBuilder();
        try (Stream<Path> files = Files.list(workspace.resolve("logs/app"))) {
            for (Path f : files.toList()) {
                sb.append(Files.readString(f));
            }
        }
        return sb.toString();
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
