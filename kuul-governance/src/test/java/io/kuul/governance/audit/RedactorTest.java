package io.kuul.governance.audit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RedactorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Redactor redactor = new Redactor();

    @Test
    void masksSensitiveKeysAtAnyDepth() {
        JsonNode in =
                JSON.readTree(
                        """
                        {"city":"Beijing","api_key":"k1","nested":{"Authorization":"Bearer t",
                         "access_token":"t2","list":[{"password":"p"},{"ok":"v"}]},
                         "apiKey":"k3","client-secret":"s"}
                        """);

        JsonNode out = redactor.redact(in);

        assertThat(out.path("city").asString()).isEqualTo("Beijing");
        assertThat(out.path("api_key").asString()).isEqualTo("***");
        assertThat(out.path("apiKey").asString()).isEqualTo("***");
        assertThat(out.path("client-secret").asString()).isEqualTo("***");
        assertThat(out.path("nested").path("Authorization").asString()).isEqualTo("***");
        assertThat(out.path("nested").path("access_token").asString()).isEqualTo("***");
        assertThat(out.path("nested").path("list").get(0).path("password").asString())
                .isEqualTo("***");
        assertThat(out.path("nested").path("list").get(1).path("ok").asString()).isEqualTo("v");
        // the input is not modified
        assertThat(in.path("api_key").asString()).isEqualTo("k1");
    }

    @Test
    void masksNonStringSensitiveValuesToo() {
        JsonNode out = redactor.redact(JSON.readTree("{\"token\":{\"value\":\"x\"},\"pin\":1}"));

        assertThat(out.path("token").asString()).isEqualTo("***");
    }

    @Test
    void truncatesLongStrings() {
        JsonNode out = redactor.redact(JSON.readTree("{\"content\":\"" + "x".repeat(600) + "\"}"));

        String content = out.path("content").asString();
        assertThat(content).startsWith("x".repeat(512)).endsWith("…(truncated)");
        assertThat(content).hasSize(512 + "…(truncated)".length());
    }

    @Test
    void masksSecretsInFreeText() {
        String text =
                "401 from https://api.example: Authorization: Bearer abc.def-123 rejected;"
                        + " key sk-ABCDEF1234567890xyz, api_key=plain123 token: \"t0k3n\"";

        String out = redactor.redact(text);

        assertThat(out)
                .doesNotContain("abc.def-123")
                .doesNotContain("sk-ABCDEF1234567890xyz")
                .doesNotContain("plain123")
                .doesNotContain("t0k3n")
                .contains("401 from https://api.example");
    }

    @Test
    void nullTextStaysNull() {
        assertThat(redactor.redact((String) null)).isNull();
    }
}
