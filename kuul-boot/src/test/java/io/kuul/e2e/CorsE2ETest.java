package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

/**
 * CORS over the real HTTP service: off unless {@code server.cors.allowed_origins} lists the origin;
 * preflight is answered before authentication, actual requests still need the API key.
 */
class CorsE2ETest {

    private static final String CONSOLE = "https://console.example.com";

    @RegisterExtension
    static WireMockExtension llm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @TempDir Path tmp;

    private final HttpClient http = HttpClient.newHttpClient();
    private RestFixture app;

    @AfterEach
    void stop() {
        if (app != null) {
            app.stop();
        }
    }

    private RestFixture start(boolean cors) throws Exception {
        app = new RestFixture(tmp, llm, "[]");
        if (cors) {
            Files.writeString(
                    app.workspace.resolve("kuul.yaml"),
                    "server:\n  cors:\n    allowed_origins: [" + CONSOLE + "]\n",
                    StandardOpenOption.APPEND);
        }
        return app.start();
    }

    private HttpResponse<String> preflight(String origin) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create(app.base + "/sessions"))
                        .header("Origin", origin)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,content-type")
                        .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String origin, String key) throws Exception {
        HttpRequest.Builder b =
                HttpRequest.newBuilder(URI.create(app.base + path)).header("Origin", origin);
        if (key != null) {
            b.header("Authorization", "Bearer " + key);
        }
        return http.send(b.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void preflightFromAListedOriginIsAnsweredWithoutAKey() throws Exception {
        start(true);

        HttpResponse<String> r = preflight(CONSOLE);

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Access-Control-Allow-Origin")).hasValue(CONSOLE);
        assertThat(r.headers().firstValue("Access-Control-Allow-Methods").orElse(""))
                .contains("POST");
        assertThat(r.headers().firstValue("Access-Control-Allow-Headers").orElse("").toLowerCase())
                .contains("authorization")
                .contains("content-type");
        assertThat(r.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
    }

    @Test
    void anOriginNotListedIsRefused() throws Exception {
        start(true);

        HttpResponse<String> r = preflight("https://evil.example.com");

        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(r.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    @Test
    void crossOriginRequestsStillNeedTheApiKey() throws Exception {
        start(true);

        assertThat(get("/profiles", CONSOLE, null).statusCode()).isEqualTo(401);

        HttpResponse<String> ok = get("/profiles", CONSOLE, RestFixture.API_KEY);
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.headers().firstValue("Access-Control-Allow-Origin")).hasValue(CONSOLE);
        assertThat(ok.headers().firstValue("Access-Control-Expose-Headers").orElse(""))
                .containsIgnoringCase("X-Trace-Id");
    }

    @Test
    void withoutConfigurationCorsStaysOff() throws Exception {
        start(false);

        HttpResponse<String> r = preflight(CONSOLE);

        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }
}
