package io.kuul.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

/**
 * {@code kuul init}: creates the workspace tree, bootstrap files, config templates and the default
 * profile. Never overwrites: existing files are skipped with a notice (FR-041). The database is
 * initialized from US-5.
 */
@Command(name = "init", description = "Create a kuul workspace (existing files are kept).")
public final class InitCommand implements Callable<Integer> {

    static final List<String> FILES =
            List.of(
                    "kuul.yaml",
                    "mcp_servers.yaml",
                    "AGENTS.md",
                    "SOUL.md",
                    "USER.md",
                    "profiles/default.yaml");

    static final List<String> DIRECTORIES =
            List.of("profiles", "skills", "memory", "plugins", "data", "logs/app", "logs/audit");

    @ParentCommand private KuulCommand parent;
    @Mixin private WorkspaceOption workspaceOption;
    @Spec private CommandSpec spec;

    @Override
    public Integer call() throws IOException {
        Path root = workspaceOption.resolve(parent.workspaceOption());
        PrintWriter out = spec.commandLine().getOut();
        for (String dir : DIRECTORIES) {
            Files.createDirectories(root.resolve(dir));
        }
        for (String file : FILES) {
            Path target = root.resolve(file);
            if (Files.exists(target)) {
                out.println("exists, skipped: " + target);
                continue;
            }
            try (InputStream in =
                    InitCommand.class.getResourceAsStream("/workspace-template/" + file)) {
                if (in == null) {
                    throw new IllegalStateException("missing template " + file);
                }
                Files.copy(in, target);
            }
            out.println("created: " + target);
        }
        Path db = root.resolve("data").resolve("kuul.db");
        boolean existed = Files.exists(db);
        try (io.kuul.storage.KuulDatabase ignored = io.kuul.storage.KuulDatabase.open(db)) {
            out.println((existed ? "database up to date: " : "created: ") + db);
        }
        out.println();
        out.println("Next: export DEEPSEEK_API_KEY=... and run: kuul chat");
        out.flush();
        return 0;
    }
}
