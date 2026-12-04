package io.kuul.governance.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.model.ToolSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpServersConfigTest {

    @TempDir Path dir;

    private McpServersConfig load(String yaml, Map<String, String> env) throws Exception {
        Path file = dir.resolve("mcp_servers.yaml");
        Files.writeString(file, yaml);
        return McpServersConfig.load(file, env::get);
    }

    @Test
    void loadsStdioAndHttpServers() throws Exception {
        McpServersConfig c =
                load(
                        """
                        github:
                          transport: stdio
                          protocol: auto
                          command: npx
                          args: [-y, "@modelcontextprotocol/server-github"]
                          env: { GITHUB_TOKEN: "${GITHUB_TOKEN}" }
                          risk: { create_issue: HIGH }
                        crm:
                          transport: http
                          protocol: 2026-07-28
                          url: https://crm.internal/mcp
                          headers: { Authorization: "Bearer ${CRM_TOKEN}" }
                        """,
                        Map.of("GITHUB_TOKEN", "gh-1", "CRM_TOKEN", "crm-1"));

        assertThat(c.servers()).containsOnlyKeys("github", "crm");
        McpServersConfig.Server gh = c.servers().get("github");
        assertThat(gh.transport()).isEqualTo(McpServersConfig.Transport.STDIO);
        assertThat(gh.protocol()).isEqualTo(McpServersConfig.Protocol.AUTO);
        assertThat(gh.command()).isEqualTo("npx");
        assertThat(gh.args()).containsExactly("-y", "@modelcontextprotocol/server-github");
        assertThat(gh.env()).containsEntry("GITHUB_TOKEN", "gh-1");
        assertThat(gh.configuredRisk("create_issue")).contains(ToolSpec.Risk.HIGH);
        assertThat(gh.configuredRisk("list_pull_requests")).isEmpty();
        McpServersConfig.Server crm = c.servers().get("crm");
        assertThat(crm.protocol()).isEqualTo(McpServersConfig.Protocol.MODERN);
        assertThat(crm.headers()).containsEntry("Authorization", "Bearer crm-1");
        assertThat(gh.toString()).doesNotContain("gh-1");
        assertThat(crm.toString()).doesNotContain("crm-1");
    }

    @Test
    void protocolDefaultsToAuto() throws Exception {
        McpServersConfig c = load("s:\n  transport: stdio\n  command: x\n", Map.of());

        assertThat(c.servers().get("s").protocol()).isEqualTo(McpServersConfig.Protocol.AUTO);
        assertThat(c.servers().get("s").args()).isEqualTo(List.of());
    }

    @Test
    void missingOrEmptyFileMeansNoServers() throws Exception {
        assertThat(
                        McpServersConfig.load(
                                        dir.resolve("absent.yaml"), Map.<String, String>of()::get)
                                .servers())
                .isEmpty();
        assertThat(load("# only comments\n{}\n", Map.of()).servers()).isEmpty();
        assertThat(load("# only comments\n", Map.of()).servers()).isEmpty();
    }

    @Test
    void stdioNeedsACommandAndHttpAUrl() {
        assertThatThrownBy(() -> load("s:\n  transport: stdio\n", Map.of()))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/s");
        assertThatThrownBy(() -> load("s:\n  transport: http\n", Map.of()))
                .isInstanceOf(ConfigException.class);
    }

    @Test
    void badServerNameIsRejected() {
        assertThatThrownBy(() -> load("Bad.Name:\n  transport: stdio\n  command: x\n", Map.of()))
                .isInstanceOf(ConfigException.class);
    }

    @Test
    void plaintextTokenIsRejected() {
        assertThatThrownBy(() ->
                        load(
                                "s:\n  transport: stdio\n  command: x\n"
                                        + "  env: { GITHUB_TOKEN: ghp_plain }\n",
                                Map.of()))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/s/env/GITHUB_TOKEN")
                .hasMessageNotContaining("ghp_plain");
    }
}
