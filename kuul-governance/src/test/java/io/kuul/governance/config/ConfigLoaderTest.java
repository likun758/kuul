package io.kuul.governance.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigLoaderTest {

    private static final String SAMPLE =
            """
            providers:
              deepseek:
                type: openai-compatible
                base_url: https://api.deepseek.com
                api_key: ${DEEPSEEK_API_KEY}
                model: deepseek-chat
              local:
                type: openai-compatible
                base_url: http://localhost:11434/v1
                model: qwen3
                timeout: 5s
            sandbox:
              file:
                allowed_paths: [./workspace]
                max_file_bytes: 1048576
              shell:
                allowed_commands: [ls, cat, git]
                timeout_seconds: 30
                max_output_bytes: 65536
              http:
                allowed_domains: [api.weather.example, "*.internal.example"]
                max_response_bytes: 1048576
                max_redirects: 5
            server:
              port: 9090
              tls:
                enabled: false
              cors:
                allowed_origins: [https://console.example.com, "http://localhost:5173"]
            session:
              idle_timeout: 30m
            agent:
              deadline: 60s
              tool_timeout: 20s
            """;

    @TempDir Path workspace;

    private ConfigLoader loader(Map<String, String> env) {
        return new ConfigLoader(env::get);
    }

    private Path write(String text) throws Exception {
        Path file = workspace.resolve("kuul.yaml");
        Files.writeString(file, text);
        return file;
    }

    @Test
    void parsesAllSections() throws Exception {
        KuulConfig config = loader(Map.of("DEEPSEEK_API_KEY", "sk-x")).load(write(SAMPLE));

        assertThat(config.providers().keySet()).containsExactly("deepseek", "local");
        KuulConfig.ProviderConfig deepseek = config.providers().get("deepseek");
        assertThat(deepseek.type()).isEqualTo("openai-compatible");
        assertThat(deepseek.baseUrl()).isEqualTo("https://api.deepseek.com");
        assertThat(deepseek.apiKey()).isEqualTo("sk-x");
        assertThat(deepseek.model()).isEqualTo("deepseek-chat");
        assertThat(deepseek.timeout()).isEqualTo(KuulConfig.ProviderConfig.DEFAULT_TIMEOUT);
        assertThat(config.providers().get("local").apiKey()).isNull();
        assertThat(config.providers().get("local").timeout()).isEqualTo(Duration.ofSeconds(5));

        assertThat(config.sandbox().file().allowedPaths()).containsExactly("./workspace");
        assertThat(config.sandbox().shell().allowedCommands()).containsExactly("ls", "cat", "git");
        assertThat(config.sandbox().http().allowedDomains())
                .containsExactly("api.weather.example", "*.internal.example");
        assertThat(config.sandbox().http().maxRedirects()).isEqualTo(5);

        assertThat(config.server().port()).isEqualTo(9090);
        assertThat(config.server().tls().enabled()).isFalse();
        assertThat(config.server().corsAllowedOrigins())
                .containsExactly("https://console.example.com", "http://localhost:5173");
        assertThat(config.session().idleTimeout()).isEqualTo(Duration.ofMinutes(30));
        assertThat(config.agent().deadline()).isEqualTo(Duration.ofSeconds(60));
        assertThat(config.agent().toolTimeout()).isEqualTo(Duration.ofSeconds(20));
    }

    @Test
    void appliesDefaultsForOptionalSections() throws Exception {
        KuulConfig config =
                loader(Map.of())
                        .load(
                                write(
                                        """
                                        providers:
                                          local:
                                            type: openai-compatible
                                            base_url: http://localhost:11434/v1
                                            model: qwen3
                                        """));
        assertThat(config.server().port()).isEqualTo(8080);
        assertThat(config.server().corsAllowedOrigins()).isEmpty();
        assertThat(config.session().idleTimeout()).isEqualTo(Duration.ofMinutes(30));
        assertThat(config.agent().deadline()).isEqualTo(Duration.ofSeconds(60));
        assertThat(config.agent().toolTimeout()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void schemaViolationReportsFileAndJsonPointer() throws Exception {
        Path file =
                write(
                        """
                        providers:
                          deepseek:
                            type: openai-compatible
                            base_url: https://api.deepseek.com
                            model: deepseek-chat
                        server:
                          port: not-a-number
                        """);
        assertThatThrownBy(() -> loader(Map.of()).load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("kuul.yaml")
                .hasMessageContaining("/server/port");
    }

    @Test
    void unsupportedProviderTypeIsRejectedByTheSchema() throws Exception {
        Path file =
                write(
                        """
                        providers:
                          claude:
                            type: anthropic
                            base_url: https://example.invalid
                            model: m
                        """);
        assertThatThrownBy(() -> loader(Map.of()).load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/providers/claude/type");
    }

    @Test
    void missingSecretFailsLoading() throws Exception {
        Path file = write(SAMPLE);
        assertThatThrownBy(() -> loader(Map.of()).load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("DEEPSEEK_API_KEY");
    }

    @Test
    void toStringNeverShowsTheApiKey() throws Exception {
        KuulConfig config =
                loader(Map.of("DEEPSEEK_API_KEY", "sk-secret-value")).load(write(SAMPLE));
        assertThat(config.toString()).doesNotContain("sk-secret-value");
        assertThat(config.providers().get("deepseek").toString()).doesNotContain("sk-secret-value");
    }

    @Test
    void zeroOrOverflowingDurationsAreConfigErrors() throws Exception {
        for (String bad : new String[] {"0s", "99999999999999999999s", "9999999999999999h"}) {
            Path file =
                    write(
                            """
                            providers:
                              local:
                                type: openai-compatible
                                base_url: http://localhost:11434/v1
                                model: qwen3
                            agent:
                              deadline: %s
                            """
                                    .formatted(bad));
            assertThatThrownBy(() -> loader(Map.of()).load(file))
                    .as(bad)
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("/agent/deadline");
        }
    }

    @Test
    void missingFileIsAConfigError() {
        assertThatThrownBy(() -> loader(Map.of()).load(workspace.resolve("absent.yaml")))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("absent.yaml");
    }

    @Test
    void anAllowedRootContainingTheWorkspaceIsRejected() throws Exception {
        String base =
                "providers:\n  l: { type: openai-compatible, base_url: http://x, model: m }\n";
        for (String root : new String[] {".", "..", workspace.toString()}) {
            Path file = write(base + "sandbox:\n  file: { allowed_paths: [\"" + root + "\"] }\n");
            assertThatThrownBy(() -> loader(Map.of()).load(file))
                    .as(root)
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("/sandbox/file/allowed_paths/0")
                    .hasMessageContaining(".kuul");
        }
        Path ok = write(base + "sandbox:\n  file: { allowed_paths: [./workspace] }\n");
        assertThat(loader(Map.of()).load(ok).sandbox().file().allowedPaths())
                .containsExactly("./workspace");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "\"*\"",
                "https://*.example.com",
                "https://console.example.com/app",
                "console.example.com",
                "ftp://console.example.com"
            })
    void corsOriginsMustBeExactOrigins(String origin) throws Exception {
        Path file =
                write(
                        """
                        providers:
                          local:
                            type: openai-compatible
                            base_url: http://localhost:11434/v1
                            model: qwen3
                        server:
                          cors:
                            allowed_origins: [%s]
                        """
                                .formatted(origin));
        assertThatThrownBy(() -> loader(Map.of()).load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/server/cors/allowed_origins");
    }
}
