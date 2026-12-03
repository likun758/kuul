package io.kuul.core.testing;

import io.kuul.core.model.ToolCall;
import io.kuul.core.provider.ProviderException;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import io.kuul.core.provider.ProviderService;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

/**
 * Test provider that returns scripted responses in order and records every request. Used to drive
 * ReAct loop branches deterministically; never talks to a real model.
 */
public final class ScriptedProvider implements ProviderService {

    private final String name;
    private final Deque<Supplier<ProviderResponse>> script = new ArrayDeque<>();
    private final List<ProviderRequest> requests = new ArrayList<>();

    public ScriptedProvider(String name) {
        this.name = name;
    }

    public ScriptedProvider thenAnswer(String content) {
        script.add(() -> new ProviderResponse(content, List.of(), null, "scripted", 0));
        return this;
    }

    public ScriptedProvider thenCallTools(ToolCall... calls) {
        script.add(() -> new ProviderResponse(null, List.of(calls), null, "scripted", 0));
        return this;
    }

    public ScriptedProvider thenRespond(ProviderResponse response) {
        script.add(() -> response);
        return this;
    }

    public ScriptedProvider thenFail(String message) {
        script.add(() -> {
            throw new ProviderException(name, message);
        });
        return this;
    }

    @Override
    public synchronized ProviderResponse chat(ProviderRequest request) {
        requests.add(request);
        Supplier<ProviderResponse> next = script.poll();
        if (next == null) {
            throw new ProviderException(
                    name, "script exhausted after " + requests.size() + " calls");
        }
        return next.get();
    }

    public synchronized List<ProviderRequest> requests() {
        return List.copyOf(requests);
    }

    public synchronized int remaining() {
        return script.size();
    }
}
