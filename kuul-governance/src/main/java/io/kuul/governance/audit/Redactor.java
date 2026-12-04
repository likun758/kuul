package io.kuul.governance.audit;

import io.kuul.core.audit.Redaction;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Masks secrets before anything is recorded (data-model.md §4): values under keys matching {@code
 * (?i)(api[_-]?key|token|secret|password|authorization)} become {@code ***}; strings longer than
 * 512 characters are cut and marked {@code …(truncated)}. Free text (error messages from SDKs,
 * summaries) is also scanned for bearer tokens, {@code sk-} keys and {@code key=value} pairs.
 */
public final class Redactor implements Redaction {

    static final String MASK = "***";
    static final String TRUNCATED = "…(truncated)";
    static final int MAX_STRING = 512;

    private static final Pattern SENSITIVE_KEY =
            Pattern.compile("(?i)(api[_-]?key|token|secret|password|authorization)");
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+");
    private static final Pattern SK_KEY = Pattern.compile("sk-[A-Za-z0-9_-]{8,}");
    private static final Pattern KEY_VALUE =
            Pattern.compile(
                    "(?i)((?:api[_-]?key|token|secret|password|authorization)[\"']?\\s*[:=]\\s*"
                            + "[\"']?)([^\\s\"',;]+)");

    @Override
    public JsonNode redact(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (node.isObject()) {
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            for (Map.Entry<String, JsonNode> e : node.properties()) {
                if (SENSITIVE_KEY.matcher(e.getKey()).find()) {
                    out.put(e.getKey(), MASK);
                } else {
                    out.set(e.getKey(), redact(e.getValue()));
                }
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = JsonNodeFactory.instance.arrayNode();
            for (JsonNode v : node.values()) {
                out.add(redact(v));
            }
            return out;
        }
        if (node.isString() && node.stringValue().length() > MAX_STRING) {
            return JsonNodeFactory.instance.stringNode(
                    node.stringValue().substring(0, MAX_STRING) + TRUNCATED);
        }
        return node;
    }

    @Override
    public String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = BEARER.matcher(text).replaceAll("$1" + MASK);
        out = SK_KEY.matcher(out).replaceAll("sk-" + MASK);
        return KEY_VALUE.matcher(out).replaceAll("$1" + MASK);
    }
}
