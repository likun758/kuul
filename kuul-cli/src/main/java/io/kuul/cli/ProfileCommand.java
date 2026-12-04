package io.kuul.cli;

import io.kuul.governance.config.ConfigException;
import io.kuul.governance.config.KuulConfig;
import io.kuul.governance.profile.ProfileLoader;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

/** {@code kuul profile list | create | show | delete}: light, no Spring. */
@Command(
        name = "profile",
        description = "Manage profiles.",
        subcommands = {
            ProfileCommand.ListProfiles.class,
            ProfileCommand.Create.class,
            ProfileCommand.Show.class,
            ProfileCommand.Delete.class
        })
public final class ProfileCommand {

    static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9-]{0,62}$");

    @ParentCommand KuulCommand root;
    @Mixin WorkspaceOption workspaceOption;

    Path workspace(WorkspaceOption leaf) {
        return WorkspaceOption.first(leaf, workspaceOption, root.workspaceOption());
    }

    static Path file(Path ws, String name) {
        return ws.resolve("profiles").resolve(name + ".yaml");
    }

    /** {@code profile list}: every profile file and whether it loads. */
    @Command(name = "list", description = "List profiles and whether each one is valid.")
    static final class ListProfiles implements Callable<Integer> {
        @ParentCommand ProfileCommand parent;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Override
        public Integer call() {
            Path ws = parent.workspace(workspaceOption);
            PrintWriter out = spec.commandLine().getOut();
            KuulConfig config;
            try {
                config = Workspaces.lenientConfig(ws);
            } catch (ConfigException e) {
                return Workspaces.fail(
                        spec.commandLine().getErr(), 2, e.getMessage(), null, "fix kuul.yaml");
            }
            ProfileLoader loader = new ProfileLoader(config, ws, name -> "unset");
            for (Path f : loader.files()) {
                String name = String.valueOf(f.getFileName()).replaceFirst("\\.ya?ml$", "");
                try {
                    loader.load(f);
                    out.printf("%-24s ok%n", name);
                } catch (ConfigException e) {
                    out.printf("%-24s invalid: %s%n", name, e.getMessage());
                }
            }
            out.flush();
            return 0;
        }
    }

    /** {@code profile create <name>}: a new profile from the default template. */
    @Command(name = "create", description = "Create a profile from the template.")
    static final class Create implements Callable<Integer> {
        @ParentCommand ProfileCommand parent;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Parameters(paramLabel = "<name>")
        String name;

        @Override
        public Integer call() throws IOException {
            PrintWriter err = spec.commandLine().getErr();
            if (!NAME.matcher(name).matches()) {
                return Workspaces.fail(
                        err,
                        2,
                        "invalid profile name '" + name + "'",
                        null,
                        "use lower-case letters, digits and -");
            }
            Path ws = parent.workspace(workspaceOption);
            Path target = file(ws, name);
            if (Files.exists(target)) {
                return Workspaces.fail(
                        err,
                        1,
                        "profile " + name + " already exists",
                        "profiles/" + name + ".yaml",
                        "choose another name or edit the file");
            }
            String template;
            try (InputStream in =
                    ProfileCommand.class.getResourceAsStream(
                            "/workspace-template/profiles/default.yaml")) {
                template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            Path dir = target.getParent();
            if (dir != null) {
                Files.createDirectories(dir);
            }
            Files.writeString(
                    target, template.replaceFirst("(?m)^name: default$", "name: " + name));
            spec.commandLine().getOut().println("created: " + target);
            return 0;
        }
    }

    /** {@code profile show <name>}: the file as written (secret references stay {@code ${…}}). */
    @Command(name = "show", description = "Print a profile file.")
    static final class Show implements Callable<Integer> {
        @ParentCommand ProfileCommand parent;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Parameters(paramLabel = "<name>")
        String name;

        @Override
        public Integer call() throws IOException {
            if (!NAME.matcher(name).matches()) {
                return Workspaces.fail(
                        spec.commandLine().getErr(),
                        2,
                        "invalid profile name '" + name + "'",
                        null,
                        null);
            }
            Path f = file(parent.workspace(workspaceOption), name);
            if (!Files.isRegularFile(f)) {
                return Workspaces.fail(
                        spec.commandLine().getErr(),
                        1,
                        "no profile " + name,
                        "profiles/" + name + ".yaml",
                        "run: kuul profile list");
            }
            spec.commandLine().getOut().print(Files.readString(f, StandardCharsets.UTF_8));
            spec.commandLine().getOut().flush();
            return 0;
        }
    }

    /** {@code profile delete <name> --yes}. */
    @Command(name = "delete", description = "Delete a profile file (needs --yes).")
    static final class Delete implements Callable<Integer> {
        @ParentCommand ProfileCommand parent;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Parameters(paramLabel = "<name>")
        String name;

        @Option(names = "--yes", description = "Confirm the deletion")
        boolean yes;

        @Override
        public Integer call() throws IOException {
            PrintWriter err = spec.commandLine().getErr();
            if (!NAME.matcher(name).matches()) {
                return Workspaces.fail(err, 2, "invalid profile name '" + name + "'", null, null);
            }
            if (!yes) {
                return Workspaces.fail(
                        err,
                        2,
                        "deleting profile " + name + " needs confirmation",
                        null,
                        "add --yes");
            }
            Path f = file(parent.workspace(workspaceOption), name);
            if (!Files.deleteIfExists(f)) {
                return Workspaces.fail(
                        err, 1, "no profile " + name, "profiles/" + name + ".yaml", null);
            }
            spec.commandLine().getOut().println("deleted: " + f);
            return 0;
        }
    }
}
