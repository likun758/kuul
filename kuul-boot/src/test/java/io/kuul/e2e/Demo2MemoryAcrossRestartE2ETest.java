package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.kuul.boot.KuulApplication;
import io.kuul.core.agent.AgentService;
import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Channel;
import io.kuul.core.model.UserId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * Demo 2 (US-3): a preference saved with {@code save_memory} survives a restart (a second, separate
 * application context on the same workspace) and reaches the model's prompt; another user and
 * another profile never see it.
 */
class Demo2MemoryAcrossRestartE2ETest {

    @RegisterExtension
    static WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PREFERENCE = "日报都用英文写";

    @TempDir Path tmp;
    private Path workspace;

    @BeforeEach
    void setUp() throws Exception {
        workspace = Files.createDirectories(tmp.resolve("demo/.kuul"));
        Files.createDirectories(workspace.resolve("profiles"));
        Files.writeString(
                workspace.resolve("kuul.yaml"),
                """
                providers:
                  deepseek:
                    type: openai-compatible
                    base_url: %s/llm
                    model: deepseek-chat
                """
                        .formatted(wm.baseUrl()));
        Files.writeString(workspace.resolve("SOUL.md"), "You are kuul.");
        for (String name : List.of("default", "ops")) {
            Files.writeString(
                    workspace.resolve("profiles/" + name + ".yaml"),
                    """
                    name: %s
                    provider: { name: deepseek }
                    tools: [save_memory, recall_memory]
                    bootstrap: [SOUL.md]
                    """
                            .formatted(name));
        }
        // first turn: the model saves the preference, then confirms; afterwards it just answers
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .atPriority(1)
                        .inScenario("demo2")
                        .whenScenarioStateIs(STARTED)
                        .willSetStateTo("saved")
                        .willReturn(
                                okJson(
                                        toolCall(
                                                "call_m1",
                                                "save_memory",
                                                JSON.createObjectNode()
                                                        .put("content", PREFERENCE)
                                                        .toString()))));
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .atPriority(1)
                        .inScenario("demo2")
                        .whenScenarioStateIs("saved")
                        .willSetStateTo("done")
                        .willReturn(okJson(answer("好的，以后日报用英文写。"))));
        // run 2: the model also looks the preference up with recall_memory
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .atPriority(1)
                        .inScenario("demo2")
                        .whenScenarioStateIs("done")
                        .willSetStateTo("recalled")
                        .willReturn(
                                okJson(
                                        toolCall(
                                                "call_m2",
                                                "recall_memory",
                                                JSON.createObjectNode()
                                                        .put("query", "英文")
                                                        .toString()))));
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .atPriority(1)
                        .inScenario("demo2")
                        .whenScenarioStateIs("recalled")
                        .willSetStateTo("finished")
                        .willReturn(okJson(answer("Daily report (in English): all good."))));
        wm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .atPriority(10)
                        .willReturn(okJson(answer("Daily report: all good."))));
    }

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(KuulApplication.class)
                .web(WebApplicationType.NONE)
                .properties("kuul.workspace=" + workspace, "logging.threshold.console=OFF")
                .run();
    }

    private static AgentResponse ask(
            ConfigurableApplicationContext ctx, String profile, String user, String message) {
        return ctx.getBean(AgentService.class)
                .process(
                        new AgentRequest(
                                profile, null, Channel.CLI, UserId.of(user), user, message));
    }

    /** The system prompt of the last request sent to the model. */
    private static String lastSystemPrompt() {
        List<LoggedRequest> requests =
                wm.findAll(postRequestedFor(urlEqualTo("/llm/chat/completions")));
        String body = requests.get(requests.size() - 1).getBodyAsString();
        return JSON.readTree(body).path("messages").get(0).path("content").asString();
    }

    @Test
    void rememberedPreferenceSurvivesARestartAndStaysWithItsOwner() throws Exception {
        // run 1: save the preference, then the process ends
        try (ConfigurableApplicationContext ctx = start()) {
            AgentResponse r = ask(ctx, "default", "alice", "记住：以后" + PREFERENCE);
            System.out.println("[Demo 2] run 1 → " + r.content());
            assertThat(r.stopReason())
                    .as("llm_calls errors: %s", llmErrors(ctx)) // seen flaky once; say why
                    .isEqualTo(AgentResponse.StopReason.FINAL_ANSWER);
        }
        Path file = workspace.resolve("memory/default/alice/MEMORY.md");
        assertThat(file).isRegularFile();
        String saved = Files.readString(file);
        System.out.println("[Demo 2] " + workspace.relativize(file) + ":\n" + saved);
        assertThat(saved).startsWith("## ").contains("- " + PREFERENCE);

        // run 2: a fresh application context; the memory reaches the prompt
        try (ConfigurableApplicationContext ctx = start()) {
            AgentResponse r = ask(ctx, "default", "alice", "写今天的日报");
            System.out.println("[Demo 2] run 2 → " + r.content());
            assertThat(r.content()).contains("English");
            assertThat(lastSystemPrompt()).contains("## MEMORY.md").contains(PREFERENCE);
            // recall_memory's result went back to the model
            wm.verify(
                    postRequestedFor(urlEqualTo("/llm/chat/completions"))
                            .withRequestBody(
                                    com.github.tomakehurst.wiremock.client.WireMock.containing(
                                            "name=recall_memory status=OK")));

            // isolation: another user, and the same user on another profile
            ask(ctx, "default", "bob", "写今天的日报");
            assertThat(lastSystemPrompt()).doesNotContain(PREFERENCE);
            ask(ctx, "ops", "alice", "写今天的日报");
            assertThat(lastSystemPrompt()).doesNotContain(PREFERENCE);
        }

        // both memory tool calls were audited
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
                            .toList();
        }
        assertThat(audit)
                .filteredOn(l -> l.contains("\"action\":\"tool_call\""))
                .hasSize(2)
                .anySatisfy(l -> assertThat(l).contains("\"target\":\"save_memory\""))
                .anySatisfy(l -> assertThat(l).contains("\"target\":\"recall_memory\""));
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

    private static java.util.List<String> llmErrors(ConfigurableApplicationContext ctx) {
        return ctx.getBean(io.kuul.storage.KuulDatabase.class)
                .jdbc()
                .sql("select coalesce(error, 'ok') from llm_calls order by created_at")
                .query(String.class)
                .list();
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
