package io.kuul.tool;

import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.ToolRegistry;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;

/** Tools by registered name. Names are unique; registering a duplicate fails. */
public final class ToolRegistryImpl implements ToolRegistry {

    private final ConcurrentSkipListMap<String, KuulTool> tools = new ConcurrentSkipListMap<>();

    public void register(KuulTool tool) {
        String name = tool.spec().name();
        if (tools.putIfAbsent(name, tool) != null) {
            throw new IllegalStateException("a tool named '" + name + "' is already registered");
        }
    }

    public void registerAll(Collection<? extends KuulTool> all) {
        all.forEach(this::register);
    }

    /**
     * Replaces every tool named {@code <namespace>.*} with {@code tools} (an MCP server's tools
     * after a reconnect). Other tools are untouched.
     */
    public void replaceNamespace(String namespace, Collection<? extends KuulTool> tools) {
        String prefix = namespace + ".";
        for (KuulTool t : tools) {
            if (!t.spec().name().startsWith(prefix)) {
                throw new IllegalArgumentException(
                        t.spec().name() + " is not in namespace " + namespace);
            }
        }
        java.util.Set<String> fresh = new java.util.HashSet<>();
        for (KuulTool t : tools) {
            KuulTool existing = this.tools.get(t.spec().name());
            if (existing != null && existing.spec().source() != ToolSpec.Source.MCP) {
                throw new IllegalStateException(
                        "a non-MCP tool named '" + t.spec().name() + "' is already registered");
            }
            this.tools.put(t.spec().name(), t);
            fresh.add(t.spec().name());
        }
        // drop tools the server no longer offers; never touch non-MCP tools
        this.tools
                .entrySet()
                .removeIf(e ->
                        e.getKey().startsWith(prefix)
                                && !fresh.contains(e.getKey())
                                && e.getValue().spec().source() == ToolSpec.Source.MCP);
    }

    @Override
    public Optional<KuulTool> find(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    @Override
    public List<ToolSpec> all() {
        return tools.values().stream().map(KuulTool::spec).toList();
    }
}
