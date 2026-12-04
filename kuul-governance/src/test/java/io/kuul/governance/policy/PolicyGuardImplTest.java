package io.kuul.governance.policy;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.PolicyDecision;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PolicyGuardImplTest {

    private final PolicyGuardImpl guard = new PolicyGuardImpl();

    private static Profile profile(List<String> tools) {
        return new Profile(
                "default",
                null,
                new Profile.ProviderRef("p", null),
                tools,
                null,
                null,
                null,
                null,
                null);
    }

    private static ToolSpec tool(String name, ToolSpec.Risk risk) {
        return new ToolSpec(
                name,
                "",
                JsonMapper.builder().build().readTree("{\"type\":\"object\"}"),
                risk,
                ToolSpec.Source.BUILTIN);
    }

    @Test
    void exactNameIsAllowed() {
        assertThat(guard.check(profile(List.of("http_get")), tool("http_get", ToolSpec.Risk.LOW)))
                .isEqualTo(PolicyDecision.allow());
        assertThat(
                        guard.check(
                                        profile(List.of("write_file")),
                                        tool("write_file", ToolSpec.Risk.HIGH))
                                .allowed())
                .isTrue();
    }

    @Test
    void anythingNotListedIsDeniedWithAReason() {
        PolicyDecision d =
                guard.check(profile(List.of("http_get")), tool("write_file", ToolSpec.Risk.HIGH));

        assertThat(d.allowed()).isFalse();
        assertThat(d.reason()).contains("write_file").contains("default");
    }

    @Test
    void emptyAllowListDeniesEverything() {
        assertThat(guard.check(profile(List.of()), tool("http_get", ToolSpec.Risk.LOW)).allowed())
                .isFalse();
    }

    @Test
    void wildcardsGrantNothingYet() {
        // wildcard grants arrive in US-4 and never cover HIGH tools; until then they grant nothing
        assertThat(
                        guard.check(profile(List.of("*")), tool("http_get", ToolSpec.Risk.LOW))
                                .allowed())
                .isFalse();
        assertThat(
                        guard.check(profile(List.of("*")), tool("write_file", ToolSpec.Risk.HIGH))
                                .allowed())
                .isFalse();
    }

    @Test
    void nameMatchIsCaseSensitive() {
        assertThat(
                        guard.check(
                                        profile(List.of("HTTP_GET")),
                                        tool("http_get", ToolSpec.Risk.LOW))
                                .allowed())
                .isFalse();
    }
}
