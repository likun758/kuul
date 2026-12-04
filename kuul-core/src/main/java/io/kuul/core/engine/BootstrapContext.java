package io.kuul.core.engine;

import java.util.List;
import java.util.Objects;

/**
 * Workspace prompt inputs for one turn, already in prompt order.
 *
 * @param identity who the agent is (inline prompt or the identity file, default {@code SOUL.md})
 * @param sections bootstrap files after the identity: {@code AGENTS.md}, {@code USER.md}, others
 * @param skills Skill bodies (filled from US-4)
 */
public record BootstrapContext(String identity, List<Section> sections, List<Section> skills) {

    /**
     * One named prompt section.
     *
     * @param name file or skill name
     * @param text content
     */
    public record Section(String name, String text) {
        public Section {
            Objects.requireNonNull(name, "name");
            text = text == null ? "" : text;
        }
    }

    public BootstrapContext {
        identity = identity == null ? "" : identity;
        sections = sections == null ? List.of() : List.copyOf(sections);
        skills = skills == null ? List.of() : List.copyOf(skills);
    }
}
