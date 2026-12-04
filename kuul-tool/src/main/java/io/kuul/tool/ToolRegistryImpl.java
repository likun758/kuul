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

    @Override
    public Optional<KuulTool> find(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    @Override
    public List<ToolSpec> all() {
        return tools.values().stream().map(KuulTool::spec).toList();
    }
}
