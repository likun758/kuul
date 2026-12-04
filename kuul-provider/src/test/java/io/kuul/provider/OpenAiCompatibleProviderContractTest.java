package io.kuul.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.core.CallContext;
import io.kuul.core.model.Message;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.provider.ProviderException;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import io.kuul.governance.config.KuulConfig;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.ai.tool.ToolCallback;
import tools.jackson.databind.json.JsonMapper;

/** Contract test of the OpenAI-compatible adapter against a mocked endpoint (no real model). */
class OpenAiCompatibleProviderContractTest {

    @RegisterExtension
    static WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CallContext CTX =
            new CallContext("trace-1", null, "default", "alice", "alice");

    /**
     * Production wiring only. "No tool executed" is proven by {@code chat()} succeeding: the final
     * {@link DefinitionOnlyToolCallback} throws on any execution attempt.
     */
    private OpenAiCompatibleProvider provider(Duration timeout) {
        return provider("sk-test", timeout);
    }

    private OpenAiCompatibleProvider provider(String apiKey, Duration timeout) {
        return new OpenAiCompatibleProvider(
                new KuulConfig.ProviderConfig(
                        "deepseek",
                        "openai-compatible",
                        wm.baseUrl(),
                        apiKey,
                        "deepseek-chat",
                        timeout));
    }

    private static ProviderRequest request(List<ToolSpec> tools) {
        return new ProviderRequest(
                "deepseek",
                List.of(Message.system("You are a helper."), Message.user("Weather in Beijing?")),
                tools,
                0.2,
                CTX);
    }

    private static ToolSpec httpGet() {
        return new ToolSpec(
                "http_get",
                "GET a URL",
                JSON.readTree(
                        "{\"type\":\"object\",\"properties\":{\"url\":{\"type\":\"string\"}}}"),
                ToolSpec.Risk.LOW,
                ToolSpec.Source.BUILTIN);
    }

    @Test
    void plainTextReplyWithUsage() {
        wm.stubFor(
                post(urlEqualTo("/chat/completions"))
                        .willReturn(okJson(ChatStubs.text("Sunny", "deepseek-chat"))));

        ProviderResponse response = provider(Duration.ofSeconds(5)).chat(request(List.of()));

        assertThat(response.content()).isEqualTo("Sunny");
        assertThat(response.toolCalls()).isEmpty();
        assertThat(response.usage().promptTokens()).isEqualTo(12);
        assertThat(response.usage().completionTokens()).isEqualTo(7);
        assertThat(response.model()).isEqualTo("deepseek-chat");
        wm.verify(
                postRequestedFor(urlEqualTo("/chat/completions"))
                        .withHeader("Authorization", equalTo("Bearer sk-test"))
                        .withRequestBody(matchingJsonPath("$.model", equalTo("deepseek-chat")))
                        .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("system")))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.messages[1].content", equalTo("Weather in Beijing?"))));
    }

    @Test
    void missingUsageMapsToNullTokens() {
        wm.stubFor(
                post(urlEqualTo("/chat/completions"))
                        .willReturn(okJson(ChatStubs.textWithoutUsage("hi"))));

        ProviderResponse response = provider(Duration.ofSeconds(5)).chat(request(List.of()));

        assertThat(response.usage().promptTokens()).isNull();
        assertThat(response.usage().completionTokens()).isNull();
    }

    @Test
    void toolCallsAreReturnedAndNeverExecuted() {
        wm.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(ChatStubs.toolCalls())));

        ProviderResponse response =
                provider(Duration.ofSeconds(5)).chat(request(List.of(httpGet())));

        assertThat(response.toolCalls()).hasSize(2);
        ToolCall first = response.toolCalls().get(0);
        assertThat(first.id()).isEqualTo("call_1");
        assertThat(first.name()).isEqualTo("http_get");
        assertThat(first.malformed()).isFalse();
        assertThat(first.arguments().path("url").asString())
                .isEqualTo("https://api.weather.example/bj");
        ToolCall second = response.toolCalls().get(1);
        assertThat(second.malformed()).isTrue();
        assertThat(second.rawArguments()).isEqualTo("{not json");

        wm.verify(
                postRequestedFor(urlEqualTo("/chat/completions"))
                        .withRequestBody(
                                matchingJsonPath("$.tools[0].function.name", equalTo("http_get")))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.tools[0].function.parameters.properties.url.type",
                                        equalTo("string"))));
    }

    @Test
    void toolHistoryRoundTripsToTheWireFormat() {
        wm.stubFor(
                post(urlEqualTo("/chat/completions"))
                        .willReturn(okJson(ChatStubs.text("done", "m"))));
        ToolCall call = ToolCall.of("call_9", "http_get", JSON.readTree("{\"url\":\"https://x\"}"));
        ProviderRequest req =
                new ProviderRequest(
                        "deepseek",
                        List.of(
                                Message.user("go"),
                                Message.assistant(null, List.of(call)),
                                Message.tool("call_9", "<<<TOOL_OUTPUT>>>ok")),
                        List.of(httpGet()),
                        null,
                        CTX);

        provider(Duration.ofSeconds(5)).chat(req);

        wm.verify(
                postRequestedFor(urlEqualTo("/chat/completions"))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.messages[1].tool_calls[0].id", equalTo("call_9")))
                        .withRequestBody(matchingJsonPath("$.messages[2].role", equalTo("tool")))
                        .withRequestBody(
                                matchingJsonPath("$.messages[2].tool_call_id", equalTo("call_9"))));
    }

    @Test
    void serverErrorBecomesProviderExceptionWithoutRetry() {
        wm.stubFor(post(urlEqualTo("/chat/completions")).willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> provider(Duration.ofSeconds(5)).chat(request(List.of())))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("deepseek")
                .hasMessageNotContaining("sk-test");
        wm.verify(1, postRequestedFor(urlEqualTo("/chat/completions")));
    }

    @Test
    void timeoutBecomesProviderException() {
        wm.stubFor(
                post(urlEqualTo("/chat/completions"))
                        .willReturn(okJson(ChatStubs.text("late", "m")).withFixedDelay(2_000)));

        assertThatThrownBy(() -> provider(Duration.ofMillis(300)).chat(request(List.of())))
                .isInstanceOf(ProviderException.class);
    }

    @Test
    void providerWithoutKeySendsNoAuthorizationHeader() {
        // a null key must never fall back to OPENAI_API_KEY from the environment
        wm.stubFor(
                post(urlEqualTo("/chat/completions"))
                        .willReturn(okJson(ChatStubs.text("hi", "m"))));

        provider(null, Duration.ofSeconds(5)).chat(request(List.of()));

        wm.verify(
                postRequestedFor(urlEqualTo("/chat/completions"))
                        .withHeader("Authorization", absent()));
    }

    @Test
    void toolCallWithoutIdIsAProviderError() {
        wm.stubFor(
                post(urlEqualTo("/chat/completions"))
                        .willReturn(
                                okJson(ChatStubs.toolCalls().replace("\"id\":\"call_1\",", ""))));

        assertThatThrownBy(() -> provider(Duration.ofSeconds(5)).chat(request(List.of(httpGet()))))
                .isInstanceOf(ProviderException.class);
    }

    @Test
    void definitionOnlyCallbackRefusesToRun() {
        ToolCallback callback = new DefinitionOnlyToolCallback(httpGet());
        assertThat(callback.getToolDefinition().name()).isEqualTo("http_get");
        assertThat(callback.getToolDefinition().inputSchema()).contains("\"url\"");
        assertThatThrownBy(() -> callback.call("{}"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ToolExecutor");
    }

    @Test
    void namespacedToolNamesAreEncodedForTheWireAndDecodedBack() {
        // OpenAI-compatible APIs only accept ^[a-zA-Z0-9_-]+$ (DeepSeek returns 400 for a dot)
        String reply =
                ChatStubs.toolCalls()
                        .replace(
                                "\"name\":\"http_get\"",
                                "\"name\":\"testsrv__list_pull_requests\"");
        wm.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(reply)));
        ToolSpec mcp =
                new ToolSpec(
                        "testsrv.list_pull_requests",
                        "List PRs",
                        JSON.readTree("{\"type\":\"object\"}"),
                        ToolSpec.Risk.LOW,
                        ToolSpec.Source.MCP);
        ToolCall earlier = ToolCall.of("call_0", "testsrv.list_pull_requests", JSON.readTree("{}"));
        ProviderRequest req =
                new ProviderRequest(
                        "deepseek",
                        List.of(
                                Message.user("go"),
                                Message.assistant(null, List.of(earlier)),
                                Message.tool("call_0", "<<<TOOL_OUTPUT>>>ok"),
                                Message.user("again")),
                        List.of(mcp),
                        null,
                        CTX);

        ProviderResponse response = provider(Duration.ofSeconds(5)).chat(req);

        assertThat(response.toolCalls().get(0).name()).isEqualTo("testsrv.list_pull_requests");
        wm.verify(
                postRequestedFor(urlEqualTo("/chat/completions"))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.tools[0].function.name",
                                        equalTo("testsrv__list_pull_requests")))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.messages[1].tool_calls[0].function.name",
                                        equalTo("testsrv__list_pull_requests"))));
        assertThat(wm.getAllServeEvents().get(0).getRequest().getBodyAsString())
                .doesNotContain("testsrv.list_pull_requests");
    }
}
