package io.kuul.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.kuul.core.CallContext;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryLlmCallRecorder;
import io.kuul.core.audit.LlmCall;
import io.kuul.core.model.Message;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import io.kuul.governance.config.KuulConfig;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Real-key smoke test (spec FR-002). Never part of the default build or CI: run with {@code ./mvnw
 * -pl kuul-provider -am verify -Psmoke}. Each provider is skipped when its key is not set; a
 * skipped provider counts as NOT passed, and both must pass before tag {@code us-1}.
 *
 * <p>Endpoints and models can be overridden with {@code DEEPSEEK_BASE_URL}, {@code DEEPSEEK_MODEL},
 * {@code MOONSHOT_BASE_URL} and {@code MOONSHOT_MODEL}.
 */
class RealProviderSmokeTest {

    private final InMemoryLlmCallRecorder calls = new InMemoryLlmCallRecorder();

    @Test
    void deepseek() {
        smoke(
                "deepseek",
                "DEEPSEEK_API_KEY",
                "DEEPSEEK_BASE_URL",
                "https://api.deepseek.com",
                "DEEPSEEK_MODEL",
                "deepseek-chat");
    }

    @Test
    void kimi() {
        smoke(
                "kimi",
                "MOONSHOT_API_KEY",
                "MOONSHOT_BASE_URL",
                "https://api.moonshot.cn/v1",
                "MOONSHOT_MODEL",
                "kimi-k2-turbo-preview");
    }

    private void smoke(
            String name,
            String keyVar,
            String urlVar,
            String defaultUrl,
            String modelVar,
            String defaultModel) {
        String key = System.getenv(keyVar);
        assumeTrue(
                key != null && !key.isBlank(),
                keyVar + " not set — " + name + " smoke test SKIPPED (not passed)");
        KuulConfig.ProviderConfig config =
                new KuulConfig.ProviderConfig(
                        name,
                        "openai-compatible",
                        env(urlVar, defaultUrl),
                        key,
                        env(modelVar, defaultModel),
                        Duration.ofSeconds(60));
        var registry = new ProviderRegistryImpl(List.of(config), calls, new InMemoryAuditSink());

        ProviderResponse response =
                registry.get(name)
                        .chat(
                                new ProviderRequest(
                                        name,
                                        List.of(Message.user("Reply with exactly the word: pong")),
                                        List.of(),
                                        0.0,
                                        new CallContext(
                                                "smoke-" + name, null, null, "smoke", null)));

        System.out.println(
                "[smoke] " + name + " (" + response.model() + ") → " + response.content());
        assertThat(response.content()).containsIgnoringCase("pong");
        assertThat(calls.calls())
                .singleElement()
                .satisfies(c -> {
                    assertThat(c.status()).isEqualTo(LlmCall.Status.OK);
                    assertThat(c.promptTokens()).isPositive();
                    assertThat(c.completionTokens()).isPositive();
                });
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }
}
