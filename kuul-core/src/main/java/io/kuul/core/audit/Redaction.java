package io.kuul.core.audit;

import tools.jackson.databind.JsonNode;

/**
 * Masks secrets before anything is recorded (tool parameters, audit summaries, error text). A port;
 * kuul-governance's {@code Redactor} implements the rule from data-model.md §4.
 */
public interface Redaction {

    /** Returns a copy with sensitive values masked and long strings truncated. */
    JsonNode redact(JsonNode node);

    /** Masks secrets that appear in free text (bearer tokens, API keys). */
    String redact(String text);

    /** No masking; for tests that are not about redaction. */
    static Redaction none() {
        return new Redaction() {
            @Override
            public JsonNode redact(JsonNode node) {
                return node;
            }

            @Override
            public String redact(String text) {
                return text;
            }
        };
    }
}
