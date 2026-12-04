package io.kuul.cli;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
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

/** {@code kuul chat}: talk to an agent in the terminal, or send one message with --message. */
@Command(name = "chat", description = "Chat with an agent (/quit to exit).")
public final class ChatCommand implements Callable<Integer> {

    @ParentCommand private KuulCommand parent;
    @Mixin private WorkspaceOption workspaceOption;
    @Spec private CommandSpec spec;

    @Option(
            names = "--profile",
            paramLabel = "<name>",
            defaultValue = "default",
            description = "Profile to use (default: ${DEFAULT-VALUE})")
    private String profile;

    @Option(
            names = "--message",
            paramLabel = "<text>",
            description = "Send one message, print the reply and exit")
    private String message;

    @Override
    public Integer call() {
        Optional<HeavyCommandRunner> runner =
                ServiceLoader.load(HeavyCommandRunner.class).findFirst();
        if (runner.isEmpty()) {
            spec.commandLine()
                    .getErr()
                    .println(
                            "kuul: chat requires kuul.jar (this light CLI only runs init and"
                                    + " offline commands)");
            return 1;
        }
        Map<String, String> options = new LinkedHashMap<>();
        options.put("profile", profile);
        if (message != null) {
            options.put("message", message);
        }
        return runner.get()
                .run(
                        new HeavyCommandRunner.Invocation(
                                "chat",
                                workspaceOption.resolve(parent.workspaceOption()),
                                options,
                                new BufferedReader(
                                        new InputStreamReader(System.in, Charset.defaultCharset())),
                                spec.commandLine().getOut(),
                                spec.commandLine().getErr()));
    }
}
