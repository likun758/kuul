package io.kuul.cli;

import io.kuul.governance.config.ConfigLoader;
import io.kuul.governance.config.KuulConfig;
import java.io.PrintWriter;
import java.nio.file.Path;

/** Helpers for light commands: workspace paths, lenient config, the CLI error format. */
final class Workspaces {

    private Workspaces() {}

    /**
     * kuul.yaml with unset environment variables filled with a placeholder: light commands inspect
     * the configuration and never need the secrets themselves.
     */
    static KuulConfig lenientConfig(Path root) {
        return new ConfigLoader(
                        name -> {
                            String v = System.getenv(name);
                            return v == null || v.isEmpty() ? "unset" : v;
                        })
                .load(root.resolve("kuul.yaml"));
    }

    /** {@code kuul: <what> (<where>) — <how to fix>} on stderr; returns {@code code}. */
    static int fail(PrintWriter err, int code, String what, String where, String fix) {
        err.println(
                "kuul: "
                        + what
                        + (where == null ? "" : " (" + where + ")")
                        + (fix == null ? "" : " — " + fix));
        err.flush();
        return code;
    }
}
