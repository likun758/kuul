package io.kuul.cli;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

/** Heavy commands: they need the full application, so they hand off to kuul.jar. */
public final class ServerCommands {

    private ServerCommands() {}

    static int handOff(CommandSpec spec, String name, Path workspace, Map<String, String> opts) {
        Optional<HeavyCommandRunner> runner =
                ServiceLoader.load(HeavyCommandRunner.class).findFirst();
        if (runner.isEmpty()) {
            return Workspaces.fail(
                    spec.commandLine().getErr(),
                    1,
                    name + " requires kuul.jar",
                    null,
                    "this light CLI only runs init and offline commands");
        }
        return runner.get()
                .run(
                        new HeavyCommandRunner.Invocation(
                                name,
                                workspace,
                                opts,
                                new BufferedReader(
                                        new InputStreamReader(System.in, Charset.defaultCharset())),
                                spec.commandLine().getOut(),
                                spec.commandLine().getErr()));
    }

    /** {@code kuul serve [--port n]}: the HTTP(S) API. */
    @Command(name = "serve", description = "Start the HTTP service (default port from kuul.yaml).")
    public static final class Serve implements Callable<Integer> {
        @ParentCommand KuulCommand root;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Option(names = "--port", paramLabel = "<n>")
        Integer port;

        @Override
        public Integer call() {
            Map<String, String> opts = new LinkedHashMap<>();
            if (port != null) {
                opts.put("port", port.toString());
            }
            return handOff(spec, "serve", workspaceOption.resolve(root.workspaceOption()), opts);
        }
    }

    /** {@code kuul gateway}: long-running process; in the core phase the same as serve. */
    @Command(name = "gateway", description = "Run as a long-lived gateway (same as serve for now).")
    public static final class Gateway implements Callable<Integer> {
        @ParentCommand KuulCommand root;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Option(names = "--port", paramLabel = "<n>")
        Integer port;

        @Override
        public Integer call() {
            Map<String, String> opts = new LinkedHashMap<>();
            if (port != null) {
                opts.put("port", port.toString());
            }
            return handOff(spec, "serve", workspaceOption.resolve(root.workspaceOption()), opts);
        }
    }

    /** {@code kuul status}. */
    @Command(name = "status", description = "Workspace, profiles, providers, MCP and database.")
    public static final class Status implements Callable<Integer> {
        @ParentCommand KuulCommand root;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Override
        public Integer call() {
            return handOff(
                    spec, "status", workspaceOption.resolve(root.workspaceOption()), Map.of());
        }
    }

    /** {@code kuul provider list}. */
    @Command(name = "provider", description = "Providers.", subcommands = Provider.List.class)
    public static final class Provider {
        @ParentCommand KuulCommand root;
        @Mixin WorkspaceOption workspaceOption;

        /** {@code provider list}. */
        @Command(name = "list", description = "List providers and whether they are reachable.")
        static final class List implements Callable<Integer> {
            @ParentCommand Provider parent;
            @Mixin WorkspaceOption workspaceOption;
            @Spec CommandSpec spec;

            @Override
            public Integer call() {
                return handOff(
                        spec,
                        "provider list",
                        WorkspaceOption.first(
                                workspaceOption,
                                parent.workspaceOption,
                                parent.root.workspaceOption()),
                        Map.of());
            }
        }
    }

    /** {@code kuul tool list [--profile p]}. */
    @Command(name = "tool", description = "Tools.", subcommands = Tool.List.class)
    public static final class Tool {
        @ParentCommand KuulCommand root;
        @Mixin WorkspaceOption workspaceOption;

        /** {@code tool list}. */
        @Command(name = "list", description = "List tools with risk and source (incl. MCP).")
        static final class List implements Callable<Integer> {
            @ParentCommand Tool parent;
            @Mixin WorkspaceOption workspaceOption;
            @Spec CommandSpec spec;

            @Option(names = "--profile", paramLabel = "<name>")
            String profile;

            @Override
            public Integer call() {
                Map<String, String> opts = new LinkedHashMap<>();
                if (profile != null) {
                    opts.put("profile", profile);
                }
                return handOff(
                        spec,
                        "tool list",
                        WorkspaceOption.first(
                                workspaceOption,
                                parent.workspaceOption,
                                parent.root.workspaceOption()),
                        opts);
            }
        }
    }
}
