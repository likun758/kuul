package io.kuul.governance.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

class SecretResolverTest {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    @TempDir Path dir;

    private SecretResolver resolver(Map<String, String> env) {
        return new SecretResolver(env::get, dir);
    }

    private JsonNode yaml(String text) {
        return YAML.readTree(text);
    }

    @Test
    void resolvesEnvironmentVariables() {
        JsonNode out =
                resolver(Map.of("DEEPSEEK_API_KEY", "sk-test"))
                        .resolve(
                                yaml("providers:\n  deepseek:\n    api_key: ${DEEPSEEK_API_KEY}\n"),
                                "kuul.yaml");
        assertThat(out.at("/providers/deepseek/api_key").asString()).isEqualTo("sk-test");
    }

    @Test
    void resolvesSecretFilesAndStripsTrailingNewline() throws Exception {
        Path secret = dir.resolve("deepseek.key");
        Files.writeString(secret, "sk-from-file\n");
        JsonNode out =
                resolver(Map.of()).resolve(yaml("api_key: ${file:" + secret + "}\n"), "kuul.yaml");
        assertThat(out.at("/api_key").asString()).isEqualTo("sk-from-file");
    }

    @Test
    void relativeSecretFilesResolveAgainstTheConfigDirectory() throws Exception {
        Files.writeString(dir.resolve("kimi.key"), "sk-kimi\r\n");
        JsonNode out = resolver(Map.of()).resolve(yaml("api_key: ${file:kimi.key}\n"), "kuul.yaml");
        assertThat(out.at("/api_key").asString()).isEqualTo("sk-kimi");
    }

    @Test
    void interpolatesPlaceholdersInsideNonSensitiveStrings() {
        JsonNode out =
                resolver(Map.of("CRM_TOKEN", "abc"))
                        .resolve(
                                yaml("headers:\n  Authorization: \"Bearer ${CRM_TOKEN}\"\n"),
                                "mcp_servers.yaml");
        assertThat(out.at("/headers/Authorization").asString()).isEqualTo("Bearer abc");
    }

    @Test
    void missingVariableNamesFilePointerAndVariable() {
        assertThatThrownBy(() ->
                        resolver(Map.of())
                                .resolve(
                                        yaml(
                                                "providers:\n  kimi:\n    api_key: ${MOONSHOT_API_KEY}\n"),
                                        "kuul.yaml"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("kuul.yaml")
                .hasMessageContaining("/providers/kimi/api_key")
                .hasMessageContaining("MOONSHOT_API_KEY");
    }

    @Test
    void missingSecretFileNamesThePath() {
        assertThatThrownBy(() ->
                        resolver(Map.of()).resolve(yaml("token: ${file:nope.key}\n"), "kuul.yaml"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/token")
                .hasMessageContaining("nope.key");
    }

    @Test
    void plaintextUnderSensitiveKeyIsRejectedWithoutEchoingTheValue() {
        for (String key :
                new String[] {
                    "api_key", "apiKey", "api-key", "token", "client_secret", "password"
                }) {
            assertThatThrownBy(() ->
                            resolver(Map.of())
                                    .resolve(
                                            yaml("x:\n  " + key + ": sk-plaintext-123\n"),
                                            "kuul.yaml"))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("/x/" + key)
                    .hasMessageNotContaining("sk-plaintext-123");
        }
    }

    @Test
    void sensitiveKeyMustBeAWholePlaceholder() {
        assertThatThrownBy(() ->
                        resolver(Map.of("K", "v"))
                                .resolve(yaml("api_key: \"prefix-${K}\"\n"), "kuul.yaml"))
                .isInstanceOf(ConfigException.class);
    }

    @Test
    void leavesOtherValuesUntouched() {
        JsonNode in = yaml("port: 8080\nlist: [a, b]\nname: deepseek\n");
        assertThat(resolver(Map.of()).resolve(in, "kuul.yaml")).isEqualTo(in);
    }

    @Test
    void credentialHeadersMustCarryAPlaceholder() {
        SecretResolver r = new SecretResolver(Map.of("CRM_TOKEN", "t-1")::get, Path.of("."));

        JsonNode ok =
                r.resolve(
                        YAML.readTree("headers: { Authorization: \"Bearer ${CRM_TOKEN}\" }"),
                        "mcp_servers.yaml");
        assertThat(ok.path("headers").path("Authorization").asString()).isEqualTo("Bearer t-1");

        assertThatThrownBy(() ->
                        r.resolve(
                                YAML.readTree("headers: { Authorization: \"Bearer abc123\" }"),
                                "mcp_servers.yaml"))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/headers/Authorization")
                .hasMessageNotContaining("abc123");
    }
}
