package io.kuul.governance.schema;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.kuul.governance.config.ConfigException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Loads the bundled JSON Schemas (Draft 2020-12) and reports violations as config errors. */
public final class JsonSchemas {

    private JsonSchemas() {}

    /** Loads a schema from the classpath, e.g. {@code schema/profile.schema.json}. */
    public static Schema load(String resource) {
        try (InputStream in = JsonSchemas.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("missing schema resource " + resource);
            }
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(in, InputFormat.JSON);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Throws a {@link ConfigException} pointing at the first violation, listing all of them. */
    public static void validate(Schema schema, JsonNode node, String fileName) {
        List<Error> errors = schema.validate(node);
        if (errors.isEmpty()) {
            return;
        }
        List<String> all = new ArrayList<>();
        for (Error e : errors) {
            all.add(e.getInstanceLocation() + " " + e.getMessage());
        }
        throw new ConfigException(
                fileName, errors.get(0).getInstanceLocation().toString(), String.join("; ", all));
    }
}
