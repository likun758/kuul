package io.kuul.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.model.Channel;
import io.kuul.core.model.UserId;
import io.kuul.storage.JdbcSessionStore;
import io.kuul.storage.KuulDatabase;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LightCommandsTest {

    @TempDir Path dir;
    private Path ws;
    private StringWriter out;
    private StringWriter err;

    @BeforeEach
    void init() {
        ws = dir.resolve(".kuul");
        assertThat(run("init")).isZero();
    }

    private int run(String... args) {
        out = new StringWriter();
        err = new StringWriter();
        String[] all = new String[args.length + 2];
        all[0] = "--workspace";
        all[1] = ws.toString();
        System.arraycopy(args, 0, all, 2, args.length);
        return KuulCommand.execute(new PrintWriter(out, true), new PrintWriter(err, true), all);
    }

    @Test
    void initAlsoCreatesTheDatabase() {
        assertThat(ws.resolve("data/kuul.db")).isRegularFile();
    }

    @Test
    void profileListShowsEachProfileAndItsState() throws Exception {
        Files.writeString(
                ws.resolve("profiles/broken.yaml"), "name: broken\nprovider: { name: nope }\n");

        assertThat(run("profile", "list")).isZero();

        assertThat(out.toString()).contains("default").contains("ok");
        assertThat(out.toString()).contains("broken").contains("/provider/name");
    }

    @Test
    void profileCreateShowAndDelete() {
        assertThat(run("profile", "create", "ops")).isZero();
        assertThat(ws.resolve("profiles/ops.yaml")).isRegularFile();
        assertThat(run("profile", "show", "ops")).isZero();
        assertThat(out.toString()).contains("name: ops").contains("provider:");

        assertThat(run("profile", "create", "ops")).isEqualTo(1);
        assertThat(err.toString())
                .startsWith("kuul: ")
                .contains("already exists")
                .contains("profiles/ops.yaml");

        assertThat(run("profile", "delete", "ops")).isEqualTo(2);
        assertThat(err.toString()).contains("--yes");
        assertThat(ws.resolve("profiles/ops.yaml")).exists();
        assertThat(run("profile", "delete", "ops", "--yes")).isZero();
        assertThat(ws.resolve("profiles/ops.yaml")).doesNotExist();
    }

    @Test
    void profileNamesAreValidated() {
        assertThat(run("profile", "create", "../evil")).isEqualTo(2);
        assertThat(run("profile", "show", "missing")).isEqualTo(1);
        assertThat(err.toString()).contains("missing");
    }

    @Test
    void profileShowKeepsSecretReferences() {
        assertThat(run("profile", "show", "default")).isZero();
        assertThat(out.toString()).doesNotContain("sk-");
    }

    @Test
    void sessionListReadsSqliteDirectly() {
        try (KuulDatabase db = KuulDatabase.open(ws.resolve("data/kuul.db"))) {
            JdbcSessionStore store = new JdbcSessionStore(db);
            store.create("default", Channel.CLI, UserId.of("alice"));
            store.archive(store.create("default", Channel.REST, UserId.of("bob")).sessionId());
        }

        assertThat(run("session", "list")).isZero();
        assertThat(out.toString())
                .contains("alice")
                .contains("bob")
                .contains("active")
                .contains("archived");
        assertThat(run("session", "list", "--status", "archived")).isZero();
        assertThat(out.toString()).contains("bob").doesNotContain("alice");
        assertThat(run("session", "list", "--status", "weird")).isEqualTo(2);
    }

    @Test
    void auditTailPrintsTheLastLines() throws Exception {
        Path audit = Files.createDirectories(ws.resolve("logs/audit"));
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            lines.append("{\"n\":").append(i).append("}\n");
        }
        Files.writeString(audit.resolve("audit-2026-12-03.jsonl"), "{\"old\":true}\n");
        Files.writeString(audit.resolve("audit-2026-12-04.jsonl"), lines);

        assertThat(run("audit", "tail", "-n", "3")).isZero();

        assertThat(out.toString().strip().lines())
                .containsExactly("{\"n\":27}", "{\"n\":28}", "{\"n\":29}");
    }

    @Test
    void auditTailWithoutAuditFilesSaysSo() {
        assertThat(run("audit", "tail")).isZero();
        assertThat(out.toString()).contains("no audit");
    }
}
