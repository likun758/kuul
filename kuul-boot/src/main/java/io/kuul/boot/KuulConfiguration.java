package io.kuul.boot;

import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryLlmCallRecorder;
import io.kuul.core.audit.InMemoryToolInvocationRecorder;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.governance.config.ConfigLoader;
import io.kuul.governance.config.KuulConfig;
import io.kuul.provider.ProviderRegistryImpl;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Explicit wiring of kuul's beans. Providers are created in code from kuul.yaml and held in a name
 * → instance map (constitution VI); nothing is discovered by bean type.
 */
@Configuration(proxyBeanMethods = false)
public class KuulConfiguration {

    /**
     * Workspace root; {@code kuul.workspace} is set from {@code --workspace} (default {@code
     * .kuul}).
     */
    @Bean
    public Workspace workspace(@Value("${kuul.workspace:.kuul}") String root) {
        return new Workspace(Path.of(root));
    }

    @Bean
    public KuulConfig kuulConfig(Workspace workspace) {
        return new ConfigLoader().load(workspace.kuulYaml());
    }

    /** In memory until US-5 stores call records in SQLite. */
    @Bean
    public InMemoryLlmCallRecorder llmCallRecorder() {
        return new InMemoryLlmCallRecorder();
    }

    /** In memory until US-5 stores tool call records in SQLite. */
    @Bean
    public InMemoryToolInvocationRecorder toolInvocationRecorder() {
        return new InMemoryToolInvocationRecorder();
    }

    /** In memory until US-2 adds the JSONL audit sink. */
    @Bean
    public InMemoryAuditSink auditSink() {
        return new InMemoryAuditSink();
    }

    @Bean
    public ProviderRegistry providerRegistry(
            KuulConfig config, InMemoryLlmCallRecorder llmCalls, InMemoryAuditSink audit) {
        return new ProviderRegistryImpl(config.providers().values(), llmCalls, audit);
    }
}
