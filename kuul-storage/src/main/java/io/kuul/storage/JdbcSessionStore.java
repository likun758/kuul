package io.kuul.storage;

import io.kuul.core.agent.AgentException;
import io.kuul.core.model.Channel;
import io.kuul.core.model.Message;
import io.kuul.core.model.Session;
import io.kuul.core.model.UserId;
import io.kuul.core.session.SessionStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.UncategorizedSQLException;

/**
 * Sessions in SQLite. Every message is saved as soon as it exists (FR-013); the partial unique
 * index keeps one active session per (channel, user, profile); archiving is terminal.
 */
public final class JdbcSessionStore implements SessionStore {

    private static final String COLUMNS =
            "session_id, tenant_id, profile_name, channel, user_id, status, messages_json,"
                    + " created_at, last_active_at, archived_at";

    private final KuulDatabase db;

    public JdbcSessionStore(KuulDatabase db) {
        this.db = db;
    }

    @Override
    public Session create(String profile, Channel channel, UserId userId) {
        String id = UUID.randomUUID().toString();
        String now = Times.format(Instant.now());
        try {
            db.writer()
                    .write(() ->
                            db.jdbc()
                                    .sql(
                                            "insert into sessions(session_id, profile_name,"
                                                    + " channel, user_id, status,"
                                                    + " messages_json, created_at,"
                                                    + " last_active_at) values (?, ?, ?,"
                                                    + " ?, 'active', '[]', ?, ?)")
                                    .params(id, profile, channel.id(), userId.value(), now, now)
                                    .update());
        } catch (DuplicateKeyException e) {
            throw new IllegalStateException(
                    "an active session already exists for "
                            + channel.id()
                            + "/"
                            + userId
                            + "/"
                            + profile,
                    e);
        } catch (UncategorizedSQLException e) {
            if (!(e.getSQLException() instanceof org.sqlite.SQLiteException se)
                    || se.getResultCode() != org.sqlite.SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE) {
                throw e;
            }
            throw new IllegalStateException(
                    "an active session already exists for "
                            + channel.id()
                            + "/"
                            + userId
                            + "/"
                            + profile,
                    e);
        }
        return find(id).orElseThrow();
    }

    @Override
    public Optional<Session> find(String sessionId) {
        return db
                .jdbc()
                .sql("select " + COLUMNS + " from sessions where session_id = ?")
                .param(sessionId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .map(JdbcSessionStore::session);
    }

    @Override
    public Optional<Session> findActive(Channel channel, UserId userId, String profile) {
        return db
                .jdbc()
                .sql(
                        "select "
                                + COLUMNS
                                + " from sessions where status = 'active' and channel = ? and"
                                + " user_id = ? and profile_name = ?")
                .params(channel.id(), userId.value(), profile)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .map(JdbcSessionStore::session);
    }

    @Override
    public void append(String sessionId, List<Message> messages) {
        db.writer()
                .write(() -> {
                    Map<String, Object> row =
                            db
                                    .jdbc()
                                    .sql(
                                            "select status, messages_json from sessions"
                                                    + " where session_id = ?")
                                    .param(sessionId)
                                    .query()
                                    .listOfRows()
                                    .stream()
                                    .findFirst()
                                    .orElseThrow(() ->
                                            new IllegalStateException("no session " + sessionId));
                    if (!"active".equals(row.get("status"))) {
                        throw new AgentException(
                                AgentException.Code.SESSION_ARCHIVED,
                                "session " + sessionId + " is archived");
                    }
                    List<Message> all =
                            new ArrayList<>(MessageCodec.read((String) row.get("messages_json")));
                    all.addAll(messages);
                    return db.jdbc()
                            .sql(
                                    "update sessions set messages_json = ?,"
                                            + " last_active_at = ? where session_id = ?")
                            .params(MessageCodec.write(all), Times.format(Instant.now()), sessionId)
                            .update();
                });
    }

    @Override
    public void archive(String sessionId) {
        db.writer()
                .write(() ->
                        db.jdbc()
                                .sql(
                                        "update sessions set status = 'archived',"
                                                + " archived_at = ? where session_id = ?"
                                                + " and status = 'active'")
                                .params(Times.format(Instant.now()), sessionId)
                                .update());
    }

    @Override
    public int archiveIdleBefore(Instant cutoff) {
        return db.writer()
                .write(() ->
                        db.jdbc()
                                .sql(
                                        "update sessions set status = 'archived',"
                                                + " archived_at = ? where status = 'active'"
                                                + " and last_active_at < ?")
                                .params(Times.format(Instant.now()), Times.format(cutoff))
                                .update());
    }

    /** Recent sessions, newest first (for {@code kuul session list}). */
    public List<Session> list(Session.Status status, int limit) {
        String where = status == null ? "" : " where status = '" + statusId(status) + "'";
        return db
                .jdbc()
                .sql(
                        "select "
                                + COLUMNS
                                + " from sessions"
                                + where
                                + " order by last_active_at desc limit ?")
                .param(limit)
                .query()
                .listOfRows()
                .stream()
                .map(JdbcSessionStore::session)
                .toList();
    }

    private static String statusId(Session.Status status) {
        return status.name().toLowerCase(Locale.ROOT);
    }

    private static Session session(Map<String, Object> r) {
        return new Session(
                (String) r.get("session_id"),
                (String) r.get("tenant_id"),
                (String) r.get("profile_name"),
                Channel.fromId((String) r.get("channel")),
                UserId.of((String) r.get("user_id")),
                Session.Status.valueOf(((String) r.get("status")).toUpperCase(Locale.ROOT)),
                MessageCodec.read((String) r.get("messages_json")),
                Instant.parse((String) r.get("created_at")),
                Instant.parse((String) r.get("last_active_at")),
                r.get("archived_at") == null ? null : Instant.parse((String) r.get("archived_at")));
    }
}
