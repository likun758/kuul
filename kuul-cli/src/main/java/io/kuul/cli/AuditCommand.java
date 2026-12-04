package io.kuul.cli;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

/** {@code kuul audit tail [-n N] [-f]}: the latest audit JSONL, no Spring. */
@Command(name = "audit", description = "Read the audit log.", subcommands = AuditCommand.Tail.class)
public final class AuditCommand {

    @ParentCommand KuulCommand root;
    @Mixin WorkspaceOption workspaceOption;

    /** {@code audit tail}. */
    @Command(name = "tail", description = "Print the last audit records; -f keeps following.")
    static final class Tail implements Callable<Integer> {
        @ParentCommand AuditCommand parent;
        @Mixin WorkspaceOption workspaceOption;
        @Spec CommandSpec spec;

        @Option(names = "-n", defaultValue = "20", paramLabel = "<N>")
        int lines;

        @Option(names = "-f", description = "Keep printing new records (Ctrl-C to stop)")
        boolean follow;

        @Override
        public Integer call() throws IOException, InterruptedException {
            PrintWriter out = spec.commandLine().getOut();
            if (lines < 1) {
                return Workspaces.fail(
                        spec.commandLine().getErr(), 2, "-n must be at least 1", null, null);
            }
            Path dir =
                    WorkspaceOption.first(
                                    workspaceOption,
                                    parent.workspaceOption,
                                    parent.root.workspaceOption())
                            .resolve("logs")
                            .resolve("audit");
            Path latest = latest(dir);
            if (latest == null) {
                out.println("no audit records yet (" + dir + ")");
                out.flush();
                return 0;
            }
            List<String> all = Files.readAllLines(latest, StandardCharsets.UTF_8);
            all.subList(Math.max(0, all.size() - lines), all.size()).forEach(out::println);
            out.flush();
            if (follow) {
                follow(latest, out);
            }
            return 0;
        }

        private static Path latest(Path dir) throws IOException {
            if (!Files.isDirectory(dir)) {
                return null;
            }
            try (Stream<Path> s = Files.list(dir)) {
                return s.filter(p -> String.valueOf(p.getFileName()).matches("audit-.*\\.jsonl"))
                        .sorted()
                        .reduce((a, b) -> b)
                        .orElse(null);
            }
        }

        private static void follow(Path file, PrintWriter out)
                throws IOException, InterruptedException {
            long pos = Files.size(file);
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(500);
                long size = Files.size(file);
                if (size > pos) {
                    try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
                        raf.seek(pos);
                        byte[] buf = new byte[(int) (size - pos)];
                        raf.readFully(buf);
                        out.print(new String(buf, StandardCharsets.UTF_8));
                        out.flush();
                    }
                    pos = size;
                }
            }
        }
    }
}
