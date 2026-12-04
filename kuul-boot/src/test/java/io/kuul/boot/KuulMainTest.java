package io.kuul.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code kuul.jar} as a user runs it: a light command prints only its own output. */
class KuulMainTest {

    @TempDir Path tmp;

    @Test
    void initPrintsNoLibraryLogging() throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process p =
                new ProcessBuilder(
                                List.of(
                                        java.toString(),
                                        // what kuul.jar's manifest (Enable-Native-Access) gives
                                        // `java -jar`; -cp does not read a manifest. verify.sh
                                        // checks the attribute is in both built JARs.
                                        "--enable-native-access=ALL-UNNAMED",
                                        "-cp",
                                        System.getProperty("java.class.path"),
                                        KuulMain.class.getName(),
                                        "init",
                                        "--workspace",
                                        tmp.resolve(".kuul").toString()))
                        .redirectErrorStream(true)
                        .start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();

        assertThat(p.exitValue()).as(out).isZero();
        assertThat(out).contains("created:").contains("kuul.db");
        assertThat(out.lines())
                .as(out)
                .allSatisfy(line ->
                        assertThat(line)
                                .matches(
                                        l ->
                                                l.isBlank()
                                                        || l.startsWith("created:")
                                                        || l.startsWith("exists")
                                                        || l.startsWith("Next:"),
                                        "is kuul's own output"));
    }
}
