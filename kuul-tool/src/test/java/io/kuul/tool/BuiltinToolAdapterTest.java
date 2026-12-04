package io.kuul.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.CallContext;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.ToolContext;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class BuiltinToolAdapterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Sample tools. */
    public static class Sample {
        ToolContext seen;

        @Tool(name = "greet", description = "Greets someone")
        public String greet(
                @ToolParam(description = "who to greet") String name,
                @ToolParam(description = "how many times", required = false) Integer times,
                ToolContext ctx) {
            seen = ctx;
            return ("hi " + name + " ").repeat(times == null ? 1 : times).strip();
        }

        @Tool(description = "Deletes everything")
        @KuulRisk(ToolSpec.Risk.HIGH)
        public ToolResult wipe() {
            return ToolResult.error("refused", false);
        }

        @Tool(description = "Fails")
        public String fail() {
            throw new IllegalStateException("broken");
        }

        public String notATool() {
            return "";
        }
    }

    private static ToolContext ctx() {
        return new ToolContext(
                new Profile(
                        "default",
                        null,
                        new Profile.ProviderRef("p", null),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null),
                new CallContext("t", "s", "default", "a", "a"));
    }

    private static KuulTool named(List<KuulTool> tools, String name) {
        return tools.stream().filter(t -> t.spec().name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void everyToolMethodBecomesAKuulTool() {
        List<KuulTool> tools = BuiltinToolAdapter.from(new Sample());

        assertThat(tools)
                .extracting(t -> t.spec().name())
                .containsExactlyInAnyOrder("greet", "wipe", "fail");
        assertThat(tools)
                .allSatisfy(t -> assertThat(t.spec().source()).isEqualTo(ToolSpec.Source.BUILTIN));
    }

    @Test
    void schemaComesFromTheMethodAndHidesTheToolContext() {
        ToolSpec spec = named(BuiltinToolAdapter.from(new Sample()), "greet").spec();

        assertThat(spec.description()).isEqualTo("Greets someone");
        assertThat(spec.risk()).isEqualTo(ToolSpec.Risk.LOW);
        JsonNode props = spec.inputSchema().path("properties");
        assertThat(props.has("name")).isTrue();
        assertThat(props.has("times")).isTrue();
        assertThat(props.has("ctx")).isFalse();
        assertThat(props.path("name").path("description").asString()).isEqualTo("who to greet");
        assertThat(spec.inputSchema().path("required").toString())
                .contains("name")
                .doesNotContain("ctx");
    }

    @Test
    void riskComesFromTheAnnotation() {
        assertThat(named(BuiltinToolAdapter.from(new Sample()), "wipe").spec().risk())
                .isEqualTo(ToolSpec.Risk.HIGH);
    }

    @Test
    void executeMapsArgumentsAndPassesTheContext() {
        Sample sample = new Sample();
        KuulTool greet = named(BuiltinToolAdapter.from(sample), "greet");
        ToolContext ctx = ctx();

        ToolResult r = greet.execute(JSON.readTree("{\"name\":\"Bo\",\"times\":2}"), ctx);

        assertThat(r).isEqualTo(ToolResult.ok("hi Bo hi Bo"));
        assertThat(sample.seen).isSameAs(ctx);
    }

    @Test
    void toolResultReturnValuesPassThrough() {
        ToolResult r =
                named(BuiltinToolAdapter.from(new Sample()), "wipe")
                        .execute(JSON.readTree("{}"), ctx());

        assertThat(r).isEqualTo(ToolResult.error("refused", false));
    }

    @Test
    void exceptionsReachTheExecutorUnwrapped() {
        KuulTool fail = named(BuiltinToolAdapter.from(new Sample()), "fail");

        assertThatThrownBy(() -> fail.execute(JSON.readTree("{}"), ctx()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("broken");
    }

    @Test
    void registryRejectsDuplicateNames() {
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(BuiltinToolAdapter.from(new Sample()));

        assertThat(registry.find("greet")).isPresent();
        assertThat(registry.find("nope")).isEmpty();
        assertThat(registry.all())
                .extracting(ToolSpec::name)
                .containsExactly("fail", "greet", "wipe");
        assertThatThrownBy(() -> registry.registerAll(BuiltinToolAdapter.from(new Sample())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already registered");
    }
}
