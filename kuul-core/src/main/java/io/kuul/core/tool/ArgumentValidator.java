package io.kuul.core.tool;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Validates tool arguments against the tool's JSON Schema (step c of the tool pipeline). A port, so
 * kuul-core needs no schema library; kuul-governance provides the implementation.
 */
public interface ArgumentValidator {

    /** Returns the violations, each naming the field; empty when the arguments are valid. */
    List<String> validate(JsonNode schema, JsonNode arguments);

    /** Accepts everything; for tests that are not about validation. */
    static ArgumentValidator acceptAll() {
        return (schema, arguments) -> List.of();
    }
}
