package io.kuul.cli;

import io.kuul.core.model.Session;
import io.kuul.storage.JdbcSessionStore;
import io.kuul.storage.KuulDatabase;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

/** {@code kuul session list [--status s]}: reads SQLite directly, no Spring. */
@Command(
        name = "session",
        description = "Inspect sessions.",
        subcommands = SessionCommand.ListSessions.class)
public final class SessionCommand {

    @ParentCommand KuulCommand root;
    @Mixin WorkspaceOption workspaceOption;

    /** {@code session list}. */
    @Command(name = "list", description = "List recent sessions (newest first).")
    static final class ListSessions implements Callable<Integer> {
        @ParentCommand SessionCommand parent;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Option(names = "--status", paramLabel = "<active|archived>")
        String status;

        @Option(names = "--limit", defaultValue = "50")
        int limit;

        @Override
        public Integer call() {
            PrintWriter out = spec.commandLine().getOut();
            Session.Status filter = null;
            if (status != null) {
                try {
                    filter = Session.Status.valueOf(status.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    return Workspaces.fail(
                            spec.commandLine().getErr(),
                            2,
                            "unknown status '" + status + "'",
                            null,
                            "use active or archived");
                }
            }
            Path ws =
                    WorkspaceOption.first(
                            workspaceOption, parent.workspaceOption, parent.root.workspaceOption());
            Path dbFile = ws.resolve("data").resolve("kuul.db");
            if (!Files.isRegularFile(dbFile)) {
                out.println("no sessions yet (no database at " + dbFile + "; run kuul init)");
                return 0;
            }
            List<Session> sessions;
            try (KuulDatabase db = KuulDatabase.openReadOnly(dbFile)) {
                sessions = new JdbcSessionStore(db).list(filter, limit);
            }
            out.printf(
                    "%-36s  %-12s  %-5s  %-20s  %-8s  %s%n",
                    "SESSION", "PROFILE", "CHAN", "USER", "STATUS", "LAST ACTIVE");
            for (Session s : sessions) {
                out.printf(
                        "%-36s  %-12s  %-5s  %-20s  %-8s  %s%n",
                        s.sessionId(),
                        s.profileName(),
                        s.channel().id(),
                        s.userId().value(),
                        s.status().name().toLowerCase(Locale.ROOT),
                        s.lastActiveAt());
            }
            out.flush();
            return 0;
        }
    }
}
