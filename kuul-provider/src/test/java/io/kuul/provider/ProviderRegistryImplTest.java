package io.kuul.provider;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.core.CallContext;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryLlmCallRecorder;
import io.kuul.core.model.Message;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.governance.config.ConfigException;
import io.kuul.governance.config.KuulConfig;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class ProviderRegistryImplTest {

    @RegisterExtension
    static WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private final InMemoryLlmCallRecorder calls = new InMemoryLlmCallRecorder();
    private final InMemoryAuditSink audit = new InMemoryAuditSink();

    private static KuulConfig.ProviderConfig config(String name, String type, String path) {
        return new KuulConfig.ProviderConfig(
                name, type, wm.baseUrl() + path, "k-" + name, name + "-model", null);
    }

    private static ProviderRequest ask(String provider) {
        return new ProviderRequest(
                provider,
                List.of(Message.user("hi")),
                List.of(),
                null,
                new CallContext("t", null, null, "cli", null));
    }

    @Test
    void routesEachNameToItsOwnEndpoint() {
        wm.stubFor(
                post(urlEqualTo("/a/chat/completions"))
                        .willReturn(okJson(ChatStubs.text("from A", "a"))));
        wm.stubFor(
                post(urlEqualTo("/b/chat/completions"))
                        .willReturn(okJson(ChatStubs.text("from B", "b"))));
        ProviderRegistryImpl registry =
                new ProviderRegistryImpl(
                        List.of(
                                config("deepseek", "openai-compatible", "/a"),
                                config("kimi", "openai-compatible", "/b")),
                        calls,
                        audit);

        assertThat(registry.names()).containsExactly("deepseek", "kimi");
        assertThat(registry.get("deepseek").chat(ask("deepseek")).content()).isEqualTo("from A");
        assertThat(registry.get("kimi").chat(ask("kimi")).content()).isEqualTo("from B");
        wm.verify(1, postRequestedFor(urlEqualTo("/a/chat/completions")));
        wm.verify(1, postRequestedFor(urlEqualTo("/b/chat/completions")));
        assertThat(calls.calls()).extracting("provider").containsExactly("deepseek", "kimi");
    }

    @Test
    void unknownNameIsAClearError() {
        ProviderRegistryImpl registry =
                new ProviderRegistryImpl(
                        List.of(config("deepseek", "openai-compatible", "")), calls, audit);
        assertThatThrownBy(() -> registry.get("gpt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("gpt")
                .hasMessageContaining("deepseek");
    }

    @Test
    void unsupportedTypeIsAConfigErrorNamingTheField() {
        assertThatThrownBy(() ->
                        new ProviderRegistryImpl(
                                List.of(config("claude", "anthropic", "")), calls, audit))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/providers/claude/type")
                .hasMessageContaining("anthropic");
    }
}
