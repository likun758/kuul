package io.kuul.core.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.agent.SessionBusyException;
import io.kuul.core.model.Channel;
import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import io.kuul.core.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InMemorySessionStoreTest {

    private final InMemorySessionStore store = new InMemorySessionStore();
    private final UserId alice = UserId.of("alice");

    @Test
    void oneActiveSessionPerChannelUserAndProfile() {
        Session s = store.create("default", Channel.CLI, alice);

        assertThat(store.findActive(Channel.CLI, alice, "default")).contains(s);
        assertThat(store.findActive(Channel.REST, alice, "default")).isEmpty();
        assertThatThrownBy(() -> store.create("default", Channel.CLI, alice))
                .isInstanceOf(IllegalStateException.class);
        assertThat(store.create("other", Channel.CLI, alice).profileName()).isEqualTo("other");
    }

    @Test
    void appendKeepsOrderAndArchiveEndsTheSession() {
        Session s = store.create("default", Channel.CLI, alice);
        store.append(s.sessionId(), List.of(Message.user("a")));
        store.append(s.sessionId(), List.of(Message.assistant("b", List.of())));

        assertThat(store.find(s.sessionId()).orElseThrow().messages())
                .extracting(Message::content)
                .containsExactly("a", "b");

        store.archive(s.sessionId());
        Session archived = store.find(s.sessionId()).orElseThrow();
        assertThat(archived.status()).isEqualTo(Session.Status.ARCHIVED);
        assertThat(archived.archivedAt()).isNotNull();
        assertThat(store.findActive(Channel.CLI, alice, "default")).isEmpty();
        assertThatThrownBy(() -> store.append(s.sessionId(), List.of(Message.user("c"))))
                .isInstanceOf(io.kuul.core.agent.AgentException.class);
        // a new active session can now be created
        assertThat(store.create("default", Channel.CLI, alice).sessionId())
                .isNotEqualTo(s.sessionId());
    }

    @Test
    void archivesIdleSessions() {
        Session s = store.create("default", Channel.CLI, alice);

        assertThat(store.archiveIdleBefore(Instant.now().minusSeconds(60))).isZero();
        assertThat(store.archiveIdleBefore(Instant.now().plusSeconds(1))).isEqualTo(1);
        assertThat(store.find(s.sessionId()).orElseThrow().status())
                .isEqualTo(Session.Status.ARCHIVED);
    }

    @Test
    void sessionLockFailsFastForASecondHolder() throws Exception {
        SessionLocks locks = new SessionLocks();
        try (SessionLocks.Lease lease = locks.acquire("s-1")) {
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            Thread other =
                    Thread.ofVirtual()
                            .start(() -> {
                                try (SessionLocks.Lease l = locks.acquire("s-1")) {
                                    thrown.set(null);
                                } catch (RuntimeException e) {
                                    thrown.set(e);
                                }
                            });
            other.join();
            assertThat(thrown.get()).isInstanceOf(SessionBusyException.class);
            assertThat(lease).isNotNull();
        }
        // released: can be taken again
        try (SessionLocks.Lease again = locks.acquire("s-1")) {
            assertThat(again).isNotNull();
        }
    }
}
