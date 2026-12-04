package io.kuul.core.model;

import java.util.List;
import java.util.Objects;

/**
 * An agent definition loaded from {@code profiles/<name>.yaml}. Validation (name pattern, provider
 * exists, skills exist, policy narrows sandbox) happens in the governance ProfileLoader.
 *
 * @param name profile name, equal to the file name
 * @param identity who the agent is
 * @param provider which named provider to call
 * @param tools allow-list of tool names or {@code <ns>.*} / {@code *} (LOW risk only)
 * @param skills skill names under {@code skills/}
 * @param policy narrows the global sandbox; never widens it
 * @param channels channels the profile is exposed on; {@code cli} only when not set
 * @param bootstrap bootstrap files injected into the prompt
 * @param settings loop settings
 */
public record Profile(
        String name,
        Identity identity,
        ProviderRef provider,
        List<String> tools,
        List<String> skills,
        SandboxPolicy policy,
        List<String> channels,
        List<String> bootstrap,
        Settings settings) {

    /** Identity: either {@code promptFile} (default SOUL.md) or inline {@code prompt}. */
    public record Identity(
            String agentName, String description, String promptFile, String prompt) {}

    /** Reference to a provider declared in kuul.yaml. */
    public record ProviderRef(String name, Double temperature) {
        public ProviderRef {
            Objects.requireNonNull(name, "provider.name");
        }
    }

    /** ReAct loop settings. */
    public record Settings(int maxIterations, int maxHistoryTurns) {
        public static final int DEFAULT_MAX_ITERATIONS = 10;
        public static final int DEFAULT_MAX_HISTORY_TURNS = 20;

        public Settings {
            if (maxIterations < 1 || maxHistoryTurns < 1) {
                throw new IllegalArgumentException(
                        "settings.max_iterations and settings.max_history_turns must be >= 1");
            }
        }

        public static Settings defaults() {
            return new Settings(DEFAULT_MAX_ITERATIONS, DEFAULT_MAX_HISTORY_TURNS);
        }
    }

    /** Channels of a profile that does not list any: the terminal only. */
    public static final List<String> DEFAULT_CHANNELS = List.of("cli");

    public Profile {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(provider, "provider");
        tools = tools == null ? List.of() : List.copyOf(tools);
        skills = skills == null ? List.of() : List.copyOf(skills);
        policy = policy == null ? SandboxPolicy.none() : policy;
        channels = List.copyOf(channels == null ? DEFAULT_CHANNELS : channels);
        bootstrap = bootstrap == null ? List.of() : List.copyOf(bootstrap);
        settings = settings == null ? Settings.defaults() : settings;
    }
}
