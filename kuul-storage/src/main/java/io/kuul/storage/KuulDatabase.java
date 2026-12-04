package io.kuul.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/**
 * The kuul database: one SQLite file ({@code .kuul/data/kuul.db}) in WAL mode with a 5 s busy
 * timeout, migrated by Flyway on open. Light CLI commands and the Spring context share this entry
 * point; no Boot auto-configuration is involved (research R4). Reads use {@link #jdbc()} directly;
 * writes go through {@link #writer()}.
 */
public final class KuulDatabase implements AutoCloseable {

    private final JdbcClient jdbc;
    private final SqliteWriteExecutor writer = new SqliteWriteExecutor();

    private KuulDatabase(SQLiteDataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    /** Opens (creating if needed) and migrates the database file. */
    public static KuulDatabase open(Path file) {
        Path abs = file.toAbsolutePath().normalize();
        try {
            Path dir = abs.getParent();
            if (dir != null) {
                Files.createDirectories(dir);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create the directory of " + abs, e);
        }
        SQLiteConfig config = new SQLiteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setBusyTimeout(5000);
        config.enforceForeignKeys(true);
        SQLiteDataSource ds = new SQLiteDataSource(config);
        ds.setUrl("jdbc:sqlite:" + abs);
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        return new KuulDatabase(ds);
    }

    /**
     * Opens an existing database for reading only: no migration, no writes (light CLI commands that
     * inspect a workspace another process may be serving).
     */
    public static KuulDatabase openReadOnly(Path file) {
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        config.setBusyTimeout(5000);
        SQLiteDataSource ds = new SQLiteDataSource(config);
        ds.setUrl("jdbc:sqlite:" + file.toAbsolutePath().normalize());
        return new KuulDatabase(ds);
    }

    public JdbcClient jdbc() {
        return jdbc;
    }

    public SqliteWriteExecutor writer() {
        return writer;
    }

    @Override
    public void close() {
        writer.close();
    }
}
