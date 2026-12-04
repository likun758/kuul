package io.kuul.tool.builtin;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.core.model.Profile;
import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.tool.BuiltinToolAdapter;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.tool.sandbox.SandboxCheckerImpl;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

class HttpGetToolTest {

    @RegisterExtension
    static WireMockExtension weather =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @TempDir Path base;

    private static final SandboxPolicy GLOBAL =
            new SandboxPolicy(
                    null,
                    null,
                    new SandboxPolicy.Http(List.of("localhost", "*.weather.example"), 64L, 5));

    private PipelineFixture fixture(SandboxPolicy global) {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(
                BuiltinToolAdapter.from(
                        new HttpTools(global, new SandboxCheckerImpl(global, base))));
        return new PipelineFixture(registry, global, base);
    }

    private String url(String path) {
        return "http://localhost:" + weather.getPort() + path;
    }

    @Test
    void httpGetIsALowRiskBuiltinTool() {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(
                BuiltinToolAdapter.from(
                        new HttpTools(GLOBAL, new SandboxCheckerImpl(GLOBAL, base))));

        ToolSpec spec = registry.find("http_get").orElseThrow().spec();
        assertThat(spec.risk()).isEqualTo(ToolSpec.Risk.LOW);
        assertThat(spec.inputSchema().path("properties").has("url")).isTrue();
    }

    @Test
    void fetchesAWhitelistedHost() {
        weather.stubFor(get(urlEqualTo("/today")).willReturn(ok("Beijing: sunny, 21C")));

        ToolResult r =
                fixture(GLOBAL)
                        .run(
                                PipelineFixture.profile(null, List.of("http_get")),
                                "http_get",
                                "{\"url\":\"" + url("/today") + "\"}");

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(r.content()).contains("HTTP 200").contains("Beijing: sunny, 21C");
    }

    @Test
    void nonWhitelistedHostIsDeniedWithoutARequest() {
        PipelineFixture f = fixture(GLOBAL);

        ToolResult r =
                f.run(
                        PipelineFixture.profile(null, List.of("http_get")),
                        "http_get",
                        "{\"url\":\"http://127.0.0.1:" + weather.getPort() + "/today\"}");

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(r.error()).contains("127.0.0.1");
        weather.verify(0, getRequestedFor(urlEqualTo("/today")));
    }

    @Test
    void wildcardMatchesSubdomainsOnly() {
        PipelineFixture f = fixture(GLOBAL);
        Profile p = PipelineFixture.profile(null, List.of("http_get"));

        assertThat(f.run(p, "http_get", "{\"url\":\"http://weather.example/x\"}").status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(p, "http_get", "{\"url\":\"http://evilweather.example/x\"}").status())
                .isEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void profilePolicyCanOnlyNarrowTheGlobalList() {
        PipelineFixture f = fixture(GLOBAL);
        weather.stubFor(get(urlEqualTo("/today")).willReturn(ok("sunny")));
        Profile narrowed =
                PipelineFixture.profile(
                        new SandboxPolicy(
                                null,
                                null,
                                new SandboxPolicy.Http(List.of("api.other.example"), null, null)),
                        List.of("http_get"));
        Profile widened =
                PipelineFixture.profile(
                        new SandboxPolicy(
                                null,
                                null,
                                new SandboxPolicy.Http(
                                        List.of("localhost", "evil.example"), null, null)),
                        List.of("http_get"));

        assertThat(f.run(narrowed, "http_get", "{\"url\":\"" + url("/today") + "\"}").status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(widened, "http_get", "{\"url\":\"http://evil.example/\"}").status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(f.run(widened, "http_get", "{\"url\":\"" + url("/today") + "\"}").status())
                .isEqualTo(ToolResult.Status.OK);
    }

    @Test
    void noHttpSectionInKuulYamlMeansNoHttpAtAll() {
        SandboxPolicy none = SandboxPolicy.none();

        ToolResult r =
                fixture(none)
                        .run(
                                PipelineFixture.profile(null, List.of("http_get")),
                                "http_get",
                                "{\"url\":\"" + url("/today") + "\"}");

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void onlyHttpAndHttpsSchemes() {
        ToolResult r =
                fixture(GLOBAL)
                        .run(
                                PipelineFixture.profile(null, List.of("http_get")),
                                "http_get",
                                "{\"url\":\"file:///etc/passwd\"}");

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void redirectToANonWhitelistedHostIsDenied() {
        weather.stubFor(
                get(urlEqualTo("/moved"))
                        .willReturn(
                                aResponse()
                                        .withStatus(302)
                                        .withHeader("Location", "http://evil.example/")));

        ToolResult r =
                fixture(GLOBAL)
                        .run(
                                PipelineFixture.profile(null, List.of("http_get")),
                                "http_get",
                                "{\"url\":\"" + url("/moved") + "\"}");

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(r.error()).contains("evil.example");
    }

    @Test
    void serverErrorsAreRetryableErrors() {
        weather.stubFor(get(urlEqualTo("/down")).willReturn(aResponse().withStatus(503)));

        PipelineFixture f = fixture(GLOBAL);
        ToolResult r =
                f.run(
                        PipelineFixture.profile(null, List.of("http_get")),
                        "http_get",
                        "{\"url\":\"" + url("/down") + "\"}");

        assertThat(r.status()).isEqualTo(ToolResult.Status.ERROR);
        assertThat(f.invocations.invocations().get(0).attempts()).isEqualTo(4);
    }

    @Test
    void responseIsCutAtTheConfiguredSize() {
        weather.stubFor(get(urlEqualTo("/big")).willReturn(ok("x".repeat(500))));

        ToolResult r =
                fixture(GLOBAL)
                        .run(
                                PipelineFixture.profile(null, List.of("http_get")),
                                "http_get",
                                "{\"url\":\"" + url("/big") + "\"}");

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(r.content())
                .contains("x".repeat(64))
                .doesNotContain("x".repeat(65))
                .contains("truncated");
    }
}
