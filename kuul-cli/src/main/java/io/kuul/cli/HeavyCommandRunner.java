package io.kuul.cli;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.Map;

/**
 * Runs heavy commands (chat, serve, ...) that need the full application. Found with {@link
 * java.util.ServiceLoader}: {@code kuul.jar} provides one that starts Spring; the light {@code
 * -exec.jar} has none, so heavy commands there explain that {@code kuul.jar} is needed.
 */
public interface HeavyCommandRunner {

    /**
     * One heavy command invocation.
     *
     * @param name command name, e.g. {@code chat}
     * @param workspace workspace directory
     * @param options command options by name, without leading dashes
     * @param in standard input
     * @param out standard output
     * @param err standard error
     */
    record Invocation(
            String name,
            Path workspace,
            Map<String, String> options,
            BufferedReader in,
            PrintWriter out,
            PrintWriter err) {

        public Invocation {
            options = Map.copyOf(options);
        }
    }

    /** Returns the process exit code (0 ok, 1 runtime error, 2 usage or configuration error). */
    int run(Invocation invocation);
}
