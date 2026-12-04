package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.boot.KuulApplication;
import io.kuul.core.CallContext;
import io.kuul.core.model.Message;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * Demo 0 — connect models by name (US-1). Boots the real Spring context from a workspace whose
 * kuul.yaml declares two providers backed by WireMock, then talks to each by name.
 */
class Demo0ProviderE2ETest {

    @RegisterExtension
    static WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final String DEEPSEEK_KEY = "sk-demo0-deepseek-7f3a9c";
    private static final String KIMI_KEY = "sk-demo0-kimi-2b8e4d";

    @TempDir Path workspace;

    @Test
    void connectsTwoProvidersByNameAndRecordsEveryCall() throws Exception {
        Files.writeString(workspace.resolve("deepseek.key"), DEEPSEEK_KEY + "\n");
        Files.writeString(workspace.resolve("kimi.key"), KIMI_KEY + "\n");
        Files.writeString(
                workspace.resolve("kuul.yaml"),
                """
                providers:
                  deepseek:
                    type: openai-compatible
                    base_url: %s/deepseek
                    api_key: ${file:deepseek.key}
                    model: deepseek-chat
                  kimi:
                    type: openai-compatible
                    base_url: %s/kimi
                    api_key: ${file:kimi.key}
                    model: kimi-k2
                """
                        .formatted(wm.baseUrl(), wm.baseUrl()));
        wm.stubFor(
                post(urlEqualTo("/deepseek/chat/completions"))
                        .willReturn(
                                okJson(chat("deepseek-chat", "\"Hello from DeepSeek\"", null))));
        wm.stubFor(
                post(urlEqualTo("/kimi/chat/completions"))
                        .willReturn(okJson(chat("kimi-k2", "\"Hello from Kimi\"", null))));
        wm.stubFor(
                post(urlEqualTo("/kimi/chat/completions"))
                        .withRequestBody(matchingJsonPath("$.tools"))
                        .atPriority(1)
                        .willReturn(okJson(chat("kimi-k2", "null", TOOL_CALLS))));

        try (ConfigurableApplicationContext ctx =
                new SpringApplicationBuilder(KuulApplication.class)
                        .web(WebApplicationType.NONE)
                        .properties("kuul.workspace=" + workspace, "logging.level.io.kuul=DEBUG")
                        .run()) {
            ProviderRegistry registry = ctx.getBean(ProviderRegistry.class);
            assertThat(registry.names()).containsExactly("deepseek", "kimi");

            // (1) each name reaches only its own endpoint
            ProviderResponse ds = registry.get("deepseek").chat(ask("deepseek", List.of()));
            ProviderResponse kimi = registry.get("kimi").chat(ask("kimi", List.of()));
            System.out.println("[Demo 0] deepseek → " + ds.content());
            System.out.println("[Demo 0] kimi     → " + kimi.content());
            assertThat(ds.content()).isEqualTo("Hello from DeepSeek");
            assertThat(kimi.content()).isEqualTo("Hello from Kimi");

            // (2) tool calls come back as data; DefinitionOnlyToolCallback throws if Spring AI ran
            // one
            ProviderResponse withTools =
                    registry.get("kimi").chat(ask("kimi", List.of(weatherTool())));
            System.out.println("[Demo 0] kimi tool calls → " + withTools.toolCalls());
            assertThat(withTools.toolCalls())
                    .singleElement()
                    .satisfies(c -> {
                        assertThat(c.name()).isEqualTo("get_weather");
                        assertThat(c.arguments().path("city").asString()).isEqualTo("Beijing");
                    });

            // (3) exactly one llm_calls row per call, with status, tokens and latency (SQLite)
            List<java.util.Map<String, Object>> calls =
                    ctx.getBean(io.kuul.storage.KuulDatabase.class)
                            .jdbc()
                            .sql("select * from llm_calls order by rowid")
                            .query()
                            .listOfRows();
            assertThat(calls)
                    .extracting(c -> c.get("provider"))
                    .containsExactly("deepseek", "kimi", "kimi");
            assertThat(calls)
                    .allSatisfy(c -> {
                        assertThat(c.get("status")).isEqualTo("ok");
                        assertThat(c.get("prompt_tokens")).isEqualTo(9);
                        assertThat(c.get("completion_tokens")).isEqualTo(4);
                        assertThat(((Number) c.get("latency_ms")).longValue())
                                .isGreaterThanOrEqualTo(0);
                    });

            // (4) keys reach the endpoints, and nowhere else
            wm.verify(
                    postRequestedFor(urlEqualTo("/deepseek/chat/completions"))
                            .withHeader("Authorization", equalTo("Bearer " + DEEPSEEK_KEY)));
            wm.verify(
                    2,
                    postRequestedFor(urlEqualTo("/kimi/chat/completions"))
                            .withHeader("Authorization", equalTo("Bearer " + KIMI_KEY)));
            assertThat(calls.toString()).doesNotContain(DEEPSEEK_KEY).doesNotContain(KIMI_KEY);
        }

        // (5) one llm_call line per call in the audit JSONL, without keys
        Path auditDir = workspace.resolve("logs/audit");
        List<String> audit = new java.util.ArrayList<>();
        try (Stream<Path> files = Files.list(auditDir)) {
            for (Path f : files.toList()) {
                audit.addAll(Files.readAllLines(f));
            }
        }
        assertThat(audit)
                .hasSize(3)
                .allSatisfy(line ->
                        assertThat(line)
                                .contains("\"action\":\"llm_call\"")
                                .doesNotContain(DEEPSEEK_KEY)
                                .doesNotContain(KIMI_KEY));

        Path logDir = workspace.resolve("logs/app");
        assertThat(logDir).isDirectory();
        try (Stream<Path> files = Files.list(logDir)) {
            for (Path f : files.toList()) {
                String log = Files.readString(f);
                assertThat(log).as("log file " + f.getFileName()).isNotEmpty();
                assertThat(log).doesNotContain(DEEPSEEK_KEY).doesNotContain(KIMI_KEY);
            }
        }
    }

    private static final String TOOL_CALLS =
            """
            [{"id":"call_w1","type":"function",
              "function":{"name":"get_weather","arguments":"{\\"city\\":\\"Beijing\\"}"}}]\
            """;

    private static String chat(String model, String content, String toolCalls) {
        String message =
                toolCalls == null
                        ? "{\"role\":\"assistant\",\"content\":" + content + "}"
                        : "{\"role\":\"assistant\",\"content\":null,\"tool_calls\":"
                                + toolCalls
                                + "}";
        return """
        {"id":"chatcmpl-demo0","object":"chat.completion","created":1764547200,"model":"%s",
         "choices":[{"index":0,"finish_reason":"%s","logprobs":null,"message":%s}],
         "usage":{"prompt_tokens":9,"completion_tokens":4,"total_tokens":13}}
        """
                .formatted(model, toolCalls == null ? "stop" : "tool_calls", message);
    }

    private static ProviderRequest ask(String provider, List<ToolSpec> tools) {
        return new ProviderRequest(
                provider,
                List.of(Message.user("Say hello and, if you can, check Beijing's weather.")),
                tools,
                null,
                new CallContext("demo0-" + provider, null, "default", "demo", "demo"));
    }

    private static ToolSpec weatherTool() {
        return new ToolSpec(
                "get_weather",
                "Current weather for a city",
                JsonMapper.builder()
                        .build()
                        .readTree(
                                "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}}"),
                ToolSpec.Risk.LOW,
                ToolSpec.Source.BUILTIN);
    }
}
