package io.kuul.governance.schema;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.kuul.core.tool.ArgumentValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;

/**
 * Validates tool arguments with networknt json-schema-validator (Draft 2020-12 unless the schema
 * says otherwise). Compiled schemas are cached per schema document.
 */
public final class JsonSchemaArgumentValidator implements ArgumentValidator {

    /** Never fetches a remote $ref / $schema: an MCP server's schema must not trigger requests. */
    private final SchemaRegistry registry =
            SchemaRegistry.withDefaultDialect(
                    SpecificationVersion.DRAFT_2020_12,
                    b -> b.schemaLoader(loader -> loader.fetchRemoteResources(false)));

    private final Map<JsonNode, Schema> cache = new ConcurrentHashMap<>();

    @Override
    public List<String> validate(JsonNode schema, JsonNode arguments) {
        List<String> out = new ArrayList<>();
        try {
            Schema compiled = cache.computeIfAbsent(schema, registry::getSchema);
            for (Error e : compiled.validate(arguments)) {
                out.add(e.getInstanceLocation() + " " + e.getMessage());
            }
        } catch (RuntimeException e) {
            out.add("the tool's input schema cannot be used: " + e.getClass().getSimpleName());
        }
        return out;
    }
}
