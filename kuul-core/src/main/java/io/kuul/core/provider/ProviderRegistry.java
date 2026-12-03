package io.kuul.core.provider;

import java.util.Set;

/** Explicit name → provider mapping built from configuration (constitution VI). */
public interface ProviderRegistry {

    /**
     * @throws IllegalArgumentException if no provider with that name is declared
     */
    ProviderService get(String name);

    Set<String> names();
}
