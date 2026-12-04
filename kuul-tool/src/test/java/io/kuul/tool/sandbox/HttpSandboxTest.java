package io.kuul.tool.sandbox;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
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
import io.kuul.tool.BuiltinToolAdapter;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.tool.builtin.HttpTools;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class HttpSandboxTest {

    @RegisterExtension
    static WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path base;

    private final InMemoryAuditSink audit = new InMemoryAuditSink();

    private ToolResult run(String tool, String argsJson, SandboxPolicy global) {
        SandboxCheckerImpl sandbox = new SandboxCheckerImpl(global, base);
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(BuiltinToolAdapter.from(new HttpTools(global, sandbox)));
        ToolExecutor executor =
                new ToolExecutor(
                        registry,
                        (p, t) -> PolicyDecision.allow(),
                        ArgumentValidator.acceptAll(),
                        sandbox,
                        new InMemoryToolInvocationRecorder(),
                        audit,
                        Redaction.none(),
                        new ToolExecutor.Limits(Duration.ofSeconds(10), 64 * 1024),
                        d -> {});
        Profile profile =
                new Profile(
                        "default",
                        null,
                        new Profile.ProviderRef("p", null),
                        List.of("http_get", "http_post"),
                        null,
                        null,
                        null,
                        null,
                        null);
        return executor.execute(
                ToolCall.of("c1", tool, JSON.readTree(argsJson)),
                new ToolContext(profile, new CallContext("t", "s", "default", "a", "a")));
    }

    private static SandboxPolicy http(int maxRedirects, String... domains) {
        return new SandboxPolicy(
                null, null, new SandboxPolicy.Http(List.of(domains), 1024L, maxRedirects));
    }

    private String url(String path) {
        return wm.baseUrl() + path;
    }

    private static String urlArgs(String url) {
        return JSON.createObjectNode().put("url", url).toString();
    }

    @Test
    void redirectChainInsideTheWhitelistIsFollowed() {
        wm.stubFor(
                get(urlEqualTo("/a"))
                        .willReturn(aResponse().withStatus(302).withHeader("Location", "/b")));
        wm.stubFor(
                get(urlEqualTo("/b"))
                        .willReturn(aResponse().withStatus(301).withHeader("Location", url("/c"))));
        wm.stubFor(get(urlEqualTo("/c")).willReturn(ok("final page")));

        ToolResult r = run("http_get", urlArgs(url("/a")), http(5, "localhost"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        assertThat(r.content()).contains("final page");
    }

    @Test
    void redirectToANonWhitelistedHostIsDeniedAtThatHop() {
        wm.stubFor(
                get(urlEqualTo("/evil"))
                        .willReturn(
                                aResponse()
                                        .withStatus(302)
                                        .withHeader("Location", "http://evil.example/steal")));

        ToolResult r = run("http_get", urlArgs(url("/evil")), http(5, "localhost"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.DENIED);
        assertThat(r.error()).contains("evil.example");
        assertThat(audit.events())
                .extracting(AuditEvent::action)
                .containsExactly(AuditEvent.Action.POLICY_DENIED);
    }

    @Test
    void tooManyRedirectsStop() {
        wm.stubFor(
                get(urlEqualTo("/loop"))
                        .willReturn(aResponse().withStatus(302).withHeader("Location", "/loop")));

        ToolResult r = run("http_get", urlArgs(url("/loop")), http(2, "localhost"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.ERROR);
        assertThat(r.error()).contains("redirects");
        wm.verify(3, getRequestedFor(urlEqualTo("/loop")));
    }

    @Test
    void zeroMaxRedirectsFollowsNone() {
        wm.stubFor(
                get(urlEqualTo("/once"))
                        .willReturn(aResponse().withStatus(302).withHeader("Location", "/c")));

        assertThat(run("http_get", urlArgs(url("/once")), http(0, "localhost")).status())
                .isEqualTo(ToolResult.Status.ERROR);
    }

    @Test
    void onlyHttpAndHttpsSchemes() {
        assertThat(run("http_get", urlArgs("file:///etc/passwd"), http(5, "localhost")).status())
                .isEqualTo(ToolResult.Status.DENIED);
        assertThat(run("http_get", urlArgs("ftp://localhost/x"), http(5, "localhost")).status())
                .isEqualTo(ToolResult.Status.DENIED);
    }

    @Test
    void wildcardMatchesSubdomainsOnly() {
        SandboxCheckerImpl c = new SandboxCheckerImpl(http(5, "*.internal.example"), base);
        Profile p =
                new Profile(
                        "p",
                        null,
                        new Profile.ProviderRef("x", null),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);
        ToolSpec spec =
                new ToolSpec(
                        "http_get",
                        "",
                        JSON.readTree("{}"),
                        ToolSpec.Risk.LOW,
                        ToolSpec.Source.BUILTIN);

        assertThat(
                        c.check(p, spec, JSON.readTree(urlArgs("https://api.internal.example/x")))
                                .allowed())
                .isTrue();
        assertThat(c.check(p, spec, JSON.readTree(urlArgs("https://internal.example/x"))).allowed())
                .isFalse();
        assertThat(
                        c.check(p, spec, JSON.readTree(urlArgs("https://badinternal.example/x")))
                                .allowed())
                .isFalse();
    }

    @Test
    void responseBodyIsCapped() {
        wm.stubFor(get(urlEqualTo("/big")).willReturn(ok("y".repeat(5000))));

        ToolResult r = run("http_get", urlArgs(url("/big")), http(5, "localhost"));

        assertThat(r.content()).contains("y".repeat(1024)).doesNotContain("y".repeat(1025));
    }

    @Test
    void httpPostIsHighRiskAndSendsTheBody() {
        wm.stubFor(post(urlEqualTo("/hook")).willReturn(ok("accepted")));
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(
                BuiltinToolAdapter.from(
                        new HttpTools(
                                http(5, "localhost"),
                                new SandboxCheckerImpl(http(5, "localhost"), base))));
        assertThat(registry.find("http_post").orElseThrow().spec().risk())
                .isEqualTo(ToolSpec.Risk.HIGH);

        ToolResult r =
                run(
                        "http_post",
                        JSON.createObjectNode()
                                .put("url", url("/hook"))
                                .put("body", "{\"text\":\"hi\"}")
                                .toString(),
                        http(5, "localhost"));

        assertThat(r.status()).isEqualTo(ToolResult.Status.OK);
        wm.verify(
                postRequestedFor(urlEqualTo("/hook"))
                        .withRequestBody(equalTo("{\"text\":\"hi\"}")));
    }
}
