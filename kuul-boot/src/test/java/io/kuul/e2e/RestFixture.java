package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.boot.KuulServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A workspace and a running kuul HTTP service, for the REST demos. */
final class RestFixture {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String API_KEY = "demo-api-key-9d1f";
    static final String PROVIDER_KEY = "sk-demo-provider-4e7a";

    private final HttpClient http = HttpClient.newHttpClient();
    final Path workspace;
    ConfigurableApplicationContext ctx;
    String base;

    RestFixture(Path tmp, WireMockExtension llm, String tools) throws Exception {
        workspace = Files.createDirectories(tmp.resolve("demo/.kuul"));
        Files.createDirectories(workspace.resolve("profiles"));
        Files.writeString(workspace.resolve("llm.key"), PROVIDER_KEY + "\n");
        Files.writeString(workspace.resolve("SOUL.md"), "You are kuul.");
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
                  file: { allowed_paths: [./workspace] }
                """
                        .formatted(llm.baseUrl()));
        Files.writeString(
                workspace.resolve("profiles/default.yaml"),
                """
                name: default
                identity: { description: Demo agent }
                provider: { name: deepseek }
                tools: %s
                channels: [cli, rest]
                bootstrap: [SOUL.md]
                """
                        .formatted(tools));
    }

    RestFixture start() {
        ctx =
                KuulServer.start(
                        workspace,
                        0,
                        Map.of("KUUL_API_KEYS", API_KEY, "logging.threshold.console", "OFF"));
        base = "http://localhost:" + KuulServer.port(ctx) + "/api/v1";
        return this;
    }

    void stop() {
        if (ctx != null) {
            ctx.close();
            ctx = null;
        }
    }

    HttpResponse<String> call(String method, String path, String body, String key)
            throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
        if (key != null) {
            b.header("Authorization", "Bearer " + key);
        }
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    JsonNode json(String method, String path, String body, int expectedStatus) throws Exception {
        HttpResponse<String> r = call(method, path, body, API_KEY);
        if (r.statusCode() != expectedStatus) {
            throw new AssertionError(
                    method + " " + path + " → " + r.statusCode() + ": " + r.body());
        }
        return JSON.readTree(r.body());
    }

    /** The model always answers with {@code text}. */
    static void answerAlways(WireMockExtension llm, String text) {
        llm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .atPriority(10)
                        .willReturn(okJson(answer(text))));
    }

    static String answer(String text) {
        return completion(
                JSON.createObjectNode().put("role", "assistant").put("content", text).toString(),
                "stop");
    }

    static String toolCall(String id, String name, String argumentsJson) {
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
