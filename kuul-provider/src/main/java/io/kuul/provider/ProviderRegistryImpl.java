package io.kuul.provider;

import io.kuul.core.audit.AuditSink;
import io.kuul.core.audit.LlmCallRecorder;
import io.kuul.core.audit.Redaction;
import io.kuul.core.provider.ProviderRegistry;
import io.kuul.core.provider.ProviderService;
import io.kuul.governance.audit.Redactor;
import io.kuul.governance.config.ConfigException;
import io.kuul.governance.config.KuulConfig;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Explicit name → provider map, created in code from kuul.yaml (constitution VI): one {@link
 * OpenAiCompatibleProvider} per entry, wrapped in a {@link RecordingProviderService}. Never looks
 * providers up by bean type.
 */
public final class ProviderRegistryImpl implements ProviderRegistry {

    static final String OPENAI_COMPATIBLE = "openai-compatible";

    private final Map<String, ProviderService> providers;

    /** Redacts provider error text with the standard {@link Redactor}. */
    public ProviderRegistryImpl(
            Collection<KuulConfig.ProviderConfig> configs,
            LlmCallRecorder recorder,
            AuditSink audit) {
        this(configs, recorder, audit, new Redactor());
    }

    public ProviderRegistryImpl(
            Collection<KuulConfig.ProviderConfig> configs,
            LlmCallRecorder recorder,
            AuditSink audit,
            Redaction redaction) {
        Map<String, ProviderService> map = new LinkedHashMap<>();
        for (KuulConfig.ProviderConfig c : configs) {
            if (!OPENAI_COMPATIBLE.equals(c.type())) {
                throw new ConfigException(
                        "kuul.yaml",
                        "/providers/" + c.name() + "/type",
                        "unsupported provider type '"
                                + c.type()
                                + "' — the core phase supports only openai-compatible");
            }
            map.put(
                    c.name(),
                    new RecordingProviderService(
                            c.name(),
                            c.model(),
                            new OpenAiCompatibleProvider(c),
                            recorder,
                            audit,
                            redaction));
        }
        this.providers = Collections.unmodifiableMap(map);
    }

    @Override
    public ProviderService get(String name) {
        ProviderService provider = providers.get(name);
        if (provider == null) {
            throw new IllegalArgumentException(
                    "unknown provider '"
                            + name
                            + "'; declared in kuul.yaml: "
                            + providers.keySet());
        }
        return provider;
    }

    @Override
    public Set<String> names() {
        return providers.keySet();
    }
}
