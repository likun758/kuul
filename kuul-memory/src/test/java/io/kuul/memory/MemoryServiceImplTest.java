package io.kuul.memory;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.memory.MemoryContext;
import io.kuul.core.memory.MemoryScope;
import io.kuul.core.model.Channel;
import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import io.kuul.core.model.UserId;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MemoryServiceImplTest {

    @TempDir Path root;

    private static Session session(String profile, String user, List<Message> messages) {
        Instant now = Instant.now();
        return new Session(
                "s-1",
                null,
                profile,
                Channel.CLI,
                UserId.of(user),
                Session.Status.ACTIVE,
                messages,
                now,
                now,
                null);
    }

    @Test
    void returnsTheWindowedHistoryAndTheScopesMemory() {
        FileLongTermMemory memory = new FileLongTermMemory(root, Clock.systemUTC());
        memory.append(new MemoryScope("default", UserId.of("alice")), "likes English");
        memory.append(new MemoryScope("default", UserId.of("bob")), "likes Chinese");
        List<Message> history = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            history.add(Message.user("q" + i));
            history.add(Message.assistant("a" + i, List.of()));
        }

        MemoryContext ctx =
                new MemoryServiceImpl(memory, name -> 2)
                        .context(session("default", "alice", history));

        assertThat(ctx.history())
                .extracting(Message::content)
                .containsExactly("q3", "a3", "q4", "a4");
        assertThat(ctx.longTermMemory()).contains("likes English").doesNotContain("Chinese");
    }

    @Test
    void aWriteIsVisibleOnTheVeryNextCall() {
        FileLongTermMemory memory = new FileLongTermMemory(root, Clock.systemUTC());
        MemoryServiceImpl service = new MemoryServiceImpl(memory, name -> 20);
        Session s = session("default", "alice", List.of(Message.user("hi")));

        assertThat(service.context(s).longTermMemory()).isEmpty();
        memory.append(new MemoryScope("default", UserId.of("alice")), "new fact");
        assertThat(service.context(s).longTermMemory()).contains("new fact");
    }
}
