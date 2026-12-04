package io.kuul.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.model.Channel;
import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import io.kuul.core.model.ToolCall;
import io.kuul.core.model.UserId;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class JdbcSessionStoreTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UserId ALICE = UserId.of("alice");

    @TempDir Path dir;
    private KuulDatabase db;
    private JdbcSessionStore store;

    @BeforeEach
    void open() {
        db = KuulDatabase.open(dir.resolve("kuul.db"));
        store = new JdbcSessionStore(db);
    }

    @AfterEach
    void close() {
        db.close();
    }

    @Test
    void roundTripsTheFullChainIncludingToolCalls() {
        Session s = store.create("default", Channel.REST, ALICE);
        ToolCall ok = ToolCall.of("c1", "http_get", JSON.readTree("{\"url\":\"https://x\"}"));
        ToolCall bad = ToolCall.malformed("c2", "write_file", "{not json");
        store.append(s.sessionId(), List.of(Message.user("weather?")));
        store.append(
                s.sessionId(),
                List.of(
                        Message.assistant(null, List.of(ok, bad)),
                        Message.tool("c1", "<<<TOOL_OUTPUT>>>sunny"),
                        Message.tool("c2", "invalid")));
        store.append(s.sessionId(), List.of(Message.assistant("It is sunny.", List.of())));

        Session loaded = store.find(s.sessionId()).orElseThrow();
        assertThat(loaded.tenantId()).isEqualTo("default");
        assertThat(loaded.channel()).isEqualTo(Channel.REST);
        assertThat(loaded.userId()).isEqualTo(ALICE);
        assertThat(loaded.messages())
                .extracting(Message::role)
                .containsExactly(
                        Message.Role.USER,
                        Message.Role.ASSISTANT,
                        Message.Role.TOOL,
                        Message.Role.TOOL,
                        Message.Role.ASSISTANT);
        List<ToolCall> calls = loaded.messages().get(1).toolCalls();
        assertThat(calls.get(0)).isEqualTo(ok);
        assertThat(calls.get(1).malformed()).isTrue();
        assertThat(calls.get(1).rawArguments()).isEqualTo("{not json");
        assertThat(loaded.messages().get(2).toolCallId()).isEqualTo("c1");
        assertThat(loaded.lastActiveAt()).isAfterOrEqualTo(loaded.createdAt());
    }

    @Test
    void oneActiveSessionPerChannelUserAndProfile() {
        Session s = store.create("default", Channel.CLI, ALICE);

        assertThat(store.findActive(Channel.CLI, ALICE, "default"))
                .map(Session::sessionId)
                .contains(s.sessionId());
        assertThatThrownBy(() -> store.create("default", Channel.CLI, ALICE))
                .isInstanceOf(IllegalStateException.class);
        // REST addresses sessions by id: several active ones per user and profile are fine
        assertThat(store.create("default", Channel.REST, ALICE)).isNotNull();
        assertThat(store.create("default", Channel.REST, ALICE)).isNotNull();
        assertThat(store.create("ops", Channel.CLI, ALICE)).isNotNull();
    }

    @Test
    void archiveIsTerminal() {
        Session s = store.create("default", Channel.CLI, ALICE);
        store.archive(s.sessionId());
        store.archive(s.sessionId()); // idempotent

        Session archived = store.find(s.sessionId()).orElseThrow();
        assertThat(archived.status()).isEqualTo(Session.Status.ARCHIVED);
        assertThat(archived.archivedAt()).isNotNull();
        assertThat(store.findActive(Channel.CLI, ALICE, "default")).isEmpty();
        assertThatThrownBy(() -> store.append(s.sessionId(), List.of(Message.user("x"))))
                .isInstanceOf(io.kuul.core.agent.AgentException.class);
        assertThat(store.create("default", Channel.CLI, ALICE).sessionId())
                .isNotEqualTo(s.sessionId());
    }

    @Test
    void archivesIdleSessions() {
        Session s = store.create("default", Channel.CLI, ALICE);

        assertThat(store.archiveIdleBefore(Instant.now().minusSeconds(60))).isZero();
        assertThat(store.archiveIdleBefore(Instant.now().plusSeconds(1))).isEqualTo(1);
        assertThat(store.find(s.sessionId()).orElseThrow().status())
                .isEqualTo(Session.Status.ARCHIVED);
    }

    @Test
    void concurrentAppendsLoseNothing() throws Exception {
        Session s = store.create("default", Channel.REST, ALICE);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            String text = "m-" + i;
            threads.add(
                    Thread.ofVirtual()
                            .start(() -> store.append(s.sessionId(), List.of(Message.user(text)))));
        }
        for (Thread t : threads) {
            t.join();
        }

        assertThat(store.find(s.sessionId()).orElseThrow().messages()).hasSize(100);
    }

    @Test
    void survivesReopeningTheFile() {
        Session s = store.create("default", Channel.REST, ALICE);
        store.append(s.sessionId(), List.of(Message.user("remember me")));
        db.close();

        db = KuulDatabase.open(dir.resolve("kuul.db"));
        store = new JdbcSessionStore(db);

        assertThat(store.find(s.sessionId()).orElseThrow().messages())
                .extracting(Message::content)
                .containsExactly("remember me");
    }

    @Test
    void unknownSessionIsEmpty() {
        assertThat(store.find("nope")).isEmpty();
    }
}
