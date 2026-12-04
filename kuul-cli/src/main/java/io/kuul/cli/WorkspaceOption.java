package io.kuul.cli;

import java.nio.file.Path;
import picocli.CommandLine.Option;

/** The global {@code --workspace} option, accepted before or after the subcommand. */
public final class WorkspaceOption {

    /** Default workspace: {@code .kuul/} in the current directory. */
    public static final String DEFAULT = ".kuul";

    @Option(
            names = "--workspace",
            paramLabel = "<dir>",
            description =
                    "Workspace directory (default: ${DEFAULT-VALUE} in the current directory)")
    String workspace;

    /** This option's value, else {@code fallback}'s, else {@code .kuul}. */
    Path resolve(WorkspaceOption fallback) {
        String value = workspace != null ? workspace : fallback == null ? null : fallback.workspace;
        return Path.of(value == null ? DEFAULT : value).toAbsolutePath().normalize();
    }
}
