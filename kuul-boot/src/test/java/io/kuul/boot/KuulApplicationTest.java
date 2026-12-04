package io.kuul.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.provider.ProviderRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

class KuulApplicationTest {

    @TempDir Path workspace;

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(KuulApplication.class)
                .web(WebApplicationType.NONE)
                .properties("kuul.workspace=" + workspace)
                .run();
    }

    @Test
    void contextLoadsWithAMinimalWorkspace() throws Exception {
        Files.writeString(
                workspace.resolve("kuul.yaml"),
                """
                providers:
                  local:
                    type: openai-compatible
                    base_url: http://localhost:11434/v1
                    model: qwen3
                """);
        try (ConfigurableApplicationContext ctx = start()) {
            assertThat(ctx.getBean(ProviderRegistry.class).names()).containsExactly("local");
        }
    }

    @Test
    void missingKuulYamlFailsStartupWithTheFileName() {
        assertThatThrownBy(this::start).rootCause().hasMessageContaining("kuul.yaml");
    }
}
