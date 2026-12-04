package io.kuul.governance.schema;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class JsonSchemaArgumentValidatorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode SCHEMA =
            JSON.readTree(
                    """
                    {"type":"object","additionalProperties":false,"required":["url"],
                     "properties":{"url":{"type":"string"},"retries":{"type":"integer"}}}
                    """);

    private final JsonSchemaArgumentValidator validator = new JsonSchemaArgumentValidator();

    @Test
    void validArgumentsHaveNoViolations() {
        assertThat(validator.validate(SCHEMA, JSON.readTree("{\"url\":\"https://x\"}"))).isEmpty();
    }

    @Test
    void violationsNameTheField() {
        assertThat(validator.validate(SCHEMA, JSON.readTree("{\"retries\":\"three\"}")))
                .anySatisfy(v -> assertThat(v).contains("url"))
                .anySatisfy(v -> assertThat(v).contains("retries"));
    }

    @Test
    void unknownFieldIsAViolationWhenTheSchemaSaysSo() {
        assertThat(validator.validate(SCHEMA, JSON.readTree("{\"url\":\"u\",\"evil\":1}")))
                .anySatisfy(v -> assertThat(v).contains("evil"));
    }

    @Test
    void anUnusableSchemaIsReportedNotThrown() {
        JsonNode broken = JSON.readTree("{\"type\":42}");

        assertThat(validator.validate(broken, JSON.readTree("{}"))).isNotNull();
    }
}
