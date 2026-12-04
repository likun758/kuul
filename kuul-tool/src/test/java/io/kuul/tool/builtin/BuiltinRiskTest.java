package io.kuul.tool.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolSpec;
import io.kuul.tool.BuiltinToolAdapter;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.tool.sandbox.SandboxCheckerImpl;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every built-in tool's risk, by name: a HIGH tool losing its annotation must fail here. */
class BuiltinRiskTest {

    @TempDir Path base;

    @Test
    void eachBuiltinHasItsDocumentedRisk() {
        SandboxPolicy none = SandboxPolicy.none();
        ToolRegistryImpl registry = new ToolRegistryImpl();
        registry.registerAll(
                BuiltinToolAdapter.from(new HttpTools(none, new SandboxCheckerImpl(none, base))));
        registry.registerAll(BuiltinToolAdapter.from(new FileTools(base, none)));
        registry.registerAll(BuiltinToolAdapter.from(new ShellTool(none, base)));

        Map<String, ToolSpec.Risk> expected =
                Map.of(
                        "http_get", ToolSpec.Risk.LOW,
                        "http_post", ToolSpec.Risk.HIGH,
                        "read_file", ToolSpec.Risk.LOW,
                        "list_dir", ToolSpec.Risk.LOW,
                        "write_file", ToolSpec.Risk.HIGH,
                        "shell", ToolSpec.Risk.HIGH);
        assertThat(registry.all()).hasSize(expected.size());
        expected.forEach((name, risk) ->
                assertThat(registry.find(name).orElseThrow().spec().risk())
                        .as(name)
                        .isEqualTo(risk));
    }
}
