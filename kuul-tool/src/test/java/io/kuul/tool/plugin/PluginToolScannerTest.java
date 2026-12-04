package io.kuul.tool.plugin;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.CallContext;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.ToolContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class PluginToolScannerTest {

    @TempDir Path tmp;

    /** Compiles {@code sources} (simple name → code, package demo) into a JAR in plugins/. */
    private Path pluginJar(String jarName, String... sources) throws Exception {
        Path src = Files.createDirectories(tmp.resolve("src-" + jarName + "/demo"));
        Path classes = Files.createDirectories(tmp.resolve("classes-" + jarName));
        List<String> args =
                new java.util.ArrayList<>(
                        List.of(
                                "-cp",
                                compileClasspath(),
                                "-parameters",
                                "-d",
                                classes.toString()));
        for (int i = 0; i < sources.length; i += 2) {
            Path file = src.resolve(sources[i] + ".java");
            Files.writeString(file, sources[i + 1]);
            args.add(file.toString());
        }
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        assertThat(javac.run(null, null, null, args.toArray(String[]::new))).isZero();
        Path plugins = Files.createDirectories(tmp.resolve("plugins"));
        Path jar = plugins.resolve(jarName + ".jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar));
                Stream<Path> files = Files.walk(classes)) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new JarEntry(classes.relativize(f).toString().replace('\\', '/')));
                Files.copy(f, out);
                out.closeEntry();
            }
        }
        return plugins;
    }

    /**
     * Where the plugin's compile-time types live. Built from the classes themselves: inside the
     * reactor, java.class.path is a manifest-only JAR pointing at target/classes directories, which
     * javac does not follow.
     */
    private static String compileClasspath() {
        return java.util.stream.Stream.of(
                        org.springframework.ai.tool.annotation.Tool.class,
                        io.kuul.tool.KuulRisk.class,
                        io.kuul.core.model.ToolSpec.class)
                .map(c -> {
                    try {
                        return Path.of(
                                        c.getProtectionDomain()
                                                .getCodeSource()
                                                .getLocation()
                                                .toURI())
                                .toString();
                    } catch (java.net.URISyntaxException e) {
                        throw new IllegalStateException(e);
                    }
                })
                .distinct()
                .collect(java.util.stream.Collectors.joining(java.io.File.pathSeparator));
    }

    private static final String GREETER =
            """
            package demo;
            import org.springframework.ai.tool.annotation.Tool;
            public class Greeter {
                @Tool(name = "greet", description = "Greets")
                public String greet(String name) { return "hello " + name; }
            }
            """;

    private static final String DANGER =
            """
            package demo;
            import org.springframework.ai.tool.annotation.Tool;
            import io.kuul.tool.KuulRisk;
            import io.kuul.core.model.ToolSpec;
            public class Danger {
                @Tool(description = "Deletes things")
                @KuulRisk(ToolSpec.Risk.HIGH)
                public String wipe() { return "wiped"; }
            }
            """;

    private static final String NOT_A_TOOL =
            """
            package demo;
            public class Helper { public String help() { return ""; } }
            """;

    @Test
    void adaptsToolClassesFromPluginJars() throws Exception {
        Path plugins =
                pluginJar("demo", "Greeter", GREETER, "Danger", DANGER, "Helper", NOT_A_TOOL);

        try (PluginToolScanner scanner = new PluginToolScanner(plugins)) {
            List<KuulTool> tools = scanner.scan();

            assertThat(tools)
                    .extracting(t -> t.spec().name())
                    .containsExactlyInAnyOrder("greet", "wipe");
            assertThat(tools)
                    .allSatisfy(
                            t -> assertThat(t.spec().source()).isEqualTo(ToolSpec.Source.PLUGIN));
            KuulTool wipe =
                    tools.stream()
                            .filter(t -> t.spec().name().equals("wipe"))
                            .findFirst()
                            .orElseThrow();
            assertThat(wipe.spec().risk()).isEqualTo(ToolSpec.Risk.HIGH);

            KuulTool greet =
                    tools.stream()
                            .filter(t -> t.spec().name().equals("greet"))
                            .findFirst()
                            .orElseThrow();
            ToolResult r =
                    greet.execute(
                            JsonMapper.builder().build().readTree("{\"name\":\"kuul\"}"),
                            new ToolContext(
                                    new Profile(
                                            "p",
                                            null,
                                            new Profile.ProviderRef("x", null),
                                            null,
                                            null,
                                            null,
                                            null,
                                            null,
                                            null),
                                    new CallContext("t", "s", "p", "a", "a")));
            assertThat(r).isEqualTo(ToolResult.ok("hello kuul"));
        }
    }

    @Test
    void noPluginsDirectoryMeansNoPlugins() throws Exception {
        try (PluginToolScanner scanner = new PluginToolScanner(tmp.resolve("absent"))) {
            assertThat(scanner.scan()).isEmpty();
        }
    }

    @Test
    void aBrokenClassDoesNotStopTheOthers() throws Exception {
        String broken =
                """
                package demo;
                import org.springframework.ai.tool.annotation.Tool;
                public class Broken {
                    public Broken() { throw new IllegalStateException("nope"); }
                    @Tool(description = "never") public String x() { return ""; }
                }
                """;
        Path plugins = pluginJar("mixed", "Greeter", GREETER, "Broken", broken);

        try (PluginToolScanner scanner = new PluginToolScanner(plugins)) {
            assertThat(scanner.scan()).extracting(t -> t.spec().name()).containsExactly("greet");
        }
    }
}
