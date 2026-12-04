package io.kuul.tool.mcp;

import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Conversions between kuul's Jackson 3 trees and the SDK's maps. */
final class McpResults {

    static final JsonMapper JSON = JsonMapper.builder().build();

    private McpResults() {}

    @SuppressWarnings("unchecked")
    static Map<String, Object> toMap(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode()
                ? Map.of()
                : JSON.convertValue(node, Map.class);
    }

    static JsonNode toTree(Map<String, Object> map) {
        return map == null ? JSON.createObjectNode().put("type", "object") : JSON.valueToTree(map);
    }

    static String describe(Throwable e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }
}
