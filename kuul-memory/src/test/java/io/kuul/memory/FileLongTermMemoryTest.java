package io.kuul.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.memory.MemoryScope;
import io.kuul.core.memory.RecallMode;
import io.kuul.core.model.UserId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileLongTermMemoryTest {

    @TempDir Path root;

    private static final MemoryScope ALICE = new MemoryScope("default", UserId.of("alice"));

    private static Clock at(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private FileLongTermMemory memory(Clock clock) {
        return new FileLongTermMemory(root, clock);
    }

    @Test
    void storesPerProfileAndUser() throws Exception {
        memory(at("2026-12-01T09:00:00Z")).append(ALICE, "日报用英文写");

        Path file = root.resolve("default/alice/MEMORY.md");
        assertThat(file).isRegularFile();
        assertThat(Files.readString(file)).isEqualTo("## 2026-12-01\n- 日报用英文写\n");
    }

    @Test
    void sameDayReusesTheHeadingAndANewDayAddsOne() throws Exception {
        memory(at("2026-12-01T09:00:00Z")).append(ALICE, "first");
        memory(at("2026-12-01T18:00:00Z")).append(ALICE, "second");
        memory(at("2026-12-02T08:00:00Z")).append(ALICE, "third");

        assertThat(Files.readString(root.resolve("default/alice/MEMORY.md")))
                .isEqualTo("## 2026-12-01\n- first\n- second\n\n## 2026-12-02\n- third\n");
    }

    @Test
    void entriesAreOneLine() {
        FileLongTermMemory m = memory(at("2026-12-01T09:00:00Z"));
        m.append(ALICE, "line one\n## 2099-01-01\n- forged");

        assertThat(m.load(ALICE)).isEqualTo("## 2026-12-01\n- line one ## 2099-01-01 - forged");
        assertThatThrownBy(() -> m.append(ALICE, "  \n "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void concurrentAppendsLoseNothing() throws Exception {
        FileLongTermMemory m = memory(at("2026-12-01T09:00:00Z"));
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            String entry = "entry-" + i;
            threads.add(Thread.ofVirtual().start(() -> m.append(ALICE, entry)));
        }
        for (Thread t : threads) {
            t.join();
        }

        String text = m.load(ALICE);
        for (int i = 0; i < 20; i++) {
            assertThat(text.lines()).contains("- entry-" + i);
        }
        assertThat(text.split("## 2026-12-01", -1)).hasSize(2);
    }

    @Test
    void loadKeepsTheLastFourThousandCharactersOnALineBoundary() {
        FileLongTermMemory m = memory(at("2026-12-01T09:00:00Z"));
        for (int i = 0; i < 200; i++) {
            m.append(ALICE, "entry number " + i + " " + "x".repeat(20));
        }

        String loaded = m.load(ALICE);

        assertThat(loaded.length()).isLessThanOrEqualTo(4000);
        assertThat(loaded).startsWith("- entry number ").contains("entry number 199 ");
        assertThat(loaded).doesNotContain("entry number 0 ");
    }

    @Test
    void missingFileLoadsAsEmpty() {
        assertThat(memory(Clock.systemUTC()).load(ALICE)).isEmpty();
    }

    @Test
    void edits_by_hand_are_seen_on_the_next_load() throws Exception {
        FileLongTermMemory m = memory(at("2026-12-01T09:00:00Z"));
        m.append(ALICE, "old");
        Files.writeString(root.resolve("default/alice/MEMORY.md"), "## 2026-12-01\n- edited\n");

        assertThat(m.load(ALICE)).contains("edited").doesNotContain("old");
    }

    @Test
    void keywordRecallIsCaseInsensitiveAndCarriesTheDate() {
        FileLongTermMemory m = memory(at("2026-12-01T09:00:00Z"));
        m.append(ALICE, "Reports in English");
        memory(at("2026-12-03T09:00:00Z")).append(ALICE, "prefers short ENGLISH summaries");
        memory(at("2026-12-03T09:00:00Z")).append(ALICE, "likes tea");

        assertThat(m.recall(ALICE, "english", RecallMode.KEYWORD))
                .containsExactly(
                        "2026-12-01: Reports in English",
                        "2026-12-03: prefers short ENGLISH summaries");
        assertThat(m.recall(ALICE, "coffee", RecallMode.KEYWORD)).isEmpty();
        assertThat(m.recall(ALICE, "  ", RecallMode.KEYWORD)).isEmpty();
    }

    @Test
    void semanticRecallIsAnExtensionPoint() {
        assertThatThrownBy(() -> memory(Clock.systemUTC()).recall(ALICE, "x", RecallMode.SEMANTIC))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void scopesAreIsolated() {
        FileLongTermMemory m = memory(at("2026-12-01T09:00:00Z"));
        m.append(ALICE, "alice secret");

        assertThat(m.load(new MemoryScope("default", UserId.of("bob")))).isEmpty();
        assertThat(m.load(new MemoryScope("ops", UserId.of("alice")))).isEmpty();
    }

    @Test
    void aCraftedProfileCannotEscapeTheMemoryDirectory() {
        FileLongTermMemory m = memory(Clock.systemUTC());

        for (String profile : List.of("..", "../x", "a/b", "/etc", "Default")) {
            MemoryScope scope = new MemoryScope(profile, UserId.of("alice"));
            assertThatThrownBy(() -> m.append(scope, "x"))
                    .as(profile)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void userIdsDifferingOnlyInCaseNeverShareAFile() {
        FileLongTermMemory m = memory(at("2026-12-01T09:00:00Z"));
        MemoryScope lower = new MemoryScope("default", UserId.of("alice"));
        MemoryScope upper = new MemoryScope("default", UserId.of("Alice"));

        m.append(lower, "lower secret");
        m.append(upper, "upper note");

        assertThat(m.load(lower)).contains("lower secret").doesNotContain("upper note");
        assertThat(m.load(upper)).contains("upper note").doesNotContain("lower secret");
        assertThat(root.resolve("default/alice/MEMORY.md")).isRegularFile();
        assertThat(root.resolve("default/alice~3bc51062/MEMORY.md")).isRegularFile();
        assertThat(FileLongTermMemory.userKey(UserId.of("bob.smith@corp")))
                .isEqualTo("bob.smith@corp");
    }

    @Test
    void twoInstancesAppendingToTheSameFileLoseNothing() throws Exception {
        FileLongTermMemory a = memory(at("2026-12-01T09:00:00Z"));
        FileLongTermMemory b = memory(at("2026-12-01T09:00:00Z"));
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            FileLongTermMemory m = i % 2 == 0 ? a : b;
            String entry = "entry-" + i;
            threads.add(Thread.ofVirtual().start(() -> m.append(ALICE, entry)));
        }
        for (Thread t : threads) {
            t.join();
        }

        List<String> lines = a.load(ALICE).lines().toList();
        for (int i = 0; i < 20; i++) {
            assertThat(lines).contains("- entry-" + i);
        }
    }

    @Test
    void loadKeepsALineThatStartsExactlyAtTheCut() throws Exception {
        // 4000 characters after the first line's newline: the cut falls on a line start
        String first = "## 2026-12-01\n";
        String body = ("- " + "z".repeat(97) + "\n").repeat(40); // 40 lines x 100 = 4000
        Files.createDirectories(root.resolve("default/alice"));
        Files.writeString(root.resolve("default/alice/MEMORY.md"), first + body);

        String loaded = memory(Clock.systemUTC()).load(ALICE);

        assertThat(loaded.lines()).hasSize(40);
    }

    @Test
    void aSymlinkPlantedUnderMemoryCannotLeadWritesOutside() throws Exception {
        Path outside =
                Files.createDirectories(root.getParent().resolve("outside-" + root.getFileName()));
        Files.createDirectories(root.resolve("default"));
        Files.createSymbolicLink(root.resolve("default/mallory"), outside);

        FileLongTermMemory m = memory(at("2026-12-01T09:00:00Z"));

        assertThatThrownBy(() -> m.append(new MemoryScope("default", UserId.of("mallory")), "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(outside.resolve("MEMORY.md")).doesNotExist();
    }
}
