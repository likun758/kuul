package io.kuul.cli;

import java.io.PrintWriter;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/**
 * Root {@code kuul} command. Subcommands are registered here as they are implemented; heavy ones
 * hand off to a {@link HeavyCommandRunner}.
 */
@Command(
        name = "kuul",
        mixinStandardHelpOptions = true,
        versionProvider = KuulVersionProvider.class,
        description = "Java-native, self-hosted, auditable enterprise Agent OS.",
        subcommands = {
            InitCommand.class,
            ChatCommand.class,
            ServerCommands.Serve.class,
            ServerCommands.Gateway.class,
            ServerCommands.Status.class,
            ServerCommands.Provider.class,
            ServerCommands.Tool.class,
            ProfileCommand.class,
            SessionCommand.class,
            AuditCommand.class
        })
public class KuulCommand implements Runnable {

    @Spec private CommandSpec spec;
    @Mixin private WorkspaceOption workspaceOption;

    /** Runs the CLI without Spring (light commands). {@code kuul.jar} delegates here as well. */
    public static void main(String[] args) {
        System.exit(execute(args));
    }

    public static int execute(String... args) {
        return new CommandLine(new KuulCommand()).execute(args);
    }

    /** Runs with the given output streams (tests, embedding). */
    public static int execute(PrintWriter out, PrintWriter err, String... args) {
        CommandLine cmd = new CommandLine(new KuulCommand());
        cmd.setOut(out);
        cmd.setErr(err);
        return cmd.execute(args);
    }

    WorkspaceOption workspaceOption() {
        return workspaceOption;
    }

    @Override
    public void run() {
        // No subcommand given: print the version, then usage.
        CommandLine cmd = spec.commandLine();
        cmd.printVersionHelp(cmd.getOut());
        cmd.getOut().println();
        cmd.usage(cmd.getOut());
    }
}
