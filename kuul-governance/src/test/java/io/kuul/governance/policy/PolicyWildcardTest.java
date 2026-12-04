package io.kuul.governance.policy;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolSpec;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PolicyWildcardTest {

    private final PolicyGuardImpl guard = new PolicyGuardImpl();

    private static Profile profile(String... tools) {
        return new Profile(
                "default",
                null,
                new Profile.ProviderRef("p", null),
                List.of(tools),
                null,
                null,
                null,
                null,
                null);
    }

    private static ToolSpec tool(String name, ToolSpec.Risk risk, ToolSpec.Source source) {
        return new ToolSpec(name, "", JsonMapper.builder().build().readTree("{}"), risk, source);
    }

    private boolean allowed(Profile p, String name, ToolSpec.Risk risk) {
        return guard.check(p, tool(name, risk, ToolSpec.Source.MCP)).allowed();
    }

    @Test
    void namespaceWildcardGrantsLowToolsInThatNamespace() {
        Profile p = profile("github.*");

        assertThat(allowed(p, "github.list_pull_requests", ToolSpec.Risk.LOW)).isTrue();
        assertThat(allowed(p, "gitlab.list_merge_requests", ToolSpec.Risk.LOW)).isFalse();
        assertThat(allowed(p, "github", ToolSpec.Risk.LOW)).isFalse();
        assertThat(allowed(p, "githubx.list", ToolSpec.Risk.LOW)).isFalse();
    }

    @Test
    void wildcardsNeverGrantHighRiskTools() {
        Profile star = profile("*");
        Profile ns = profile("github.*");

        assertThat(allowed(star, "http_get", ToolSpec.Risk.LOW)).isTrue();
        assertThat(allowed(ns, "github.create_issue", ToolSpec.Risk.HIGH)).isFalse();
        assertThat(allowed(star, "github.create_issue", ToolSpec.Risk.HIGH)).isFalse();
        for (String high : List.of("shell", "write_file", "http_post")) {
            assertThat(
                            guard.check(
                                            star,
                                            tool(high, ToolSpec.Risk.HIGH, ToolSpec.Source.BUILTIN))
                                    .allowed())
                    .as(high)
                    .isFalse();
        }
    }

    @Test
    void builtinHighRiskNamesAreNeverWildcardGrantedEvenIfMislabelled() {
        // a HIGH tool registered without its risk annotation must still not slip through "*"
        Profile star = profile("*");

        for (String high : List.of("shell", "write_file", "http_post")) {
            assertThat(
                            guard.check(
                                            star,
                                            tool(high, ToolSpec.Risk.LOW, ToolSpec.Source.BUILTIN))
                                    .allowed())
                    .as(high)
                    .isFalse();
        }
    }

    @Test
    void highRiskToolsAreGrantedByExactName() {
        assertThat(allowed(profile("*", "shell"), "shell", ToolSpec.Risk.HIGH)).isTrue();
        assertThat(
                        allowed(
                                profile("github.*", "github.create_issue"),
                                "github.create_issue",
                                ToolSpec.Risk.HIGH))
                .isTrue();
    }

    @Test
    void deniedReasonExplainsTheWildcardRule() {
        assertThat(
                        guard.check(
                                        profile("*"),
                                        tool("shell", ToolSpec.Risk.HIGH, ToolSpec.Source.BUILTIN))
                                .reason())
                .contains("shell")
                .contains("by name");
    }
}
