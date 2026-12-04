package io.kuul.memory;

import io.kuul.core.memory.LongTermMemory;
import io.kuul.core.memory.MemoryScope;
import io.kuul.core.memory.RecallMode;
import io.kuul.core.model.UserId;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Long-term memory as human-editable Markdown: {@code memory/<profile>/<user>/MEMORY.md}, one file
 * per (profile, user). Entries go under a {@code ## YYYY-MM-DD} heading (same-day entries share
 * it). Never cached: every call reads the file, so hand edits take effect at once. Appends hold an
 * in-process lock per file plus a {@link FileLock}, so concurrent writers lose nothing.
 */
public final class FileLongTermMemory implements LongTermMemory {

    /** {@link #load} returns at most this many characters, cut at a line boundary. */
    static final int MAX_LOAD_CHARS = 4000;

    /** Refuse to append to a memory file beyond this size (it is meant to be a few KB). */
    static final long MAX_FILE_BYTES = 16L * 1024 * 1024;

    private static final String FILE = "MEMORY.md";
    private static final String HEADING = "## ";
    private static final Pattern PROFILE = Pattern.compile("^[a-z][a-z0-9-]{0,62}$");
    private static final Pattern LINE_BREAKS = Pattern.compile("\\s*\\R\\s*");

    /** One lock per real file path, shared by every instance in the JVM. */
    private static final ConcurrentHashMap<Path, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    private final Path root;
    private final Clock clock;

    /**
     * @param root the {@code memory/} directory of the workspace
     * @param clock source of the date headings
     */
    public FileLongTermMemory(Path root, Clock clock) {
        this.root = root.toAbsolutePath().normalize();
        this.clock = clock;
    }

    @Override
    public void append(MemoryScope scope, String entry) {
        String line = entry == null ? "" : LINE_BREAKS.matcher(entry.strip()).replaceAll(" ");
        if (line.isEmpty()) {
            throw new IllegalArgumentException("a memory entry cannot be empty");
        }
        Path file = file(scope);
        String today = LocalDate.now(clock).toString();
        ReentrantLock lock;
        try {
            Path dir = file.getParent();
            if (dir != null) {
                Files.createDirectories(dir);
                file = dir.toRealPath().resolve(FILE);
                // a symlink planted under memory/ must not lead writes outside it
                if (!file.startsWith(root.toRealPath())) {
                    throw new IllegalArgumentException("memory path escapes the memory directory");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("could not create memory directory for " + file, e);
        }
        lock = LOCKS.computeIfAbsent(file, f -> new ReentrantLock());
        lock.lock();
        try {
            try (FileChannel ch =
                            FileChannel.open(
                                    file,
                                    StandardOpenOption.CREATE,
                                    StandardOpenOption.READ,
                                    StandardOpenOption.WRITE);
                    FileLock ignored = ch.lock()) {
                String current = read(ch);
                String addition = addition(current, today, line);
                ch.write(ByteBuffer.wrap(addition.getBytes(StandardCharsets.UTF_8)), ch.size());
                ch.force(true);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("could not write memory " + file, e);
        } finally {
            lock.unlock();
        }
    }

    /** Text to append: the entry, under today's heading unless it is already the last one. */
    private static String addition(String current, String today, String line) {
        StringBuilder sb = new StringBuilder();
        if (!current.isEmpty() && !current.endsWith("\n")) {
            sb.append('\n');
        }
        if (!today.equals(lastHeading(current))) {
            if (!current.isBlank()) {
                sb.append('\n');
            }
            sb.append(HEADING).append(today).append('\n');
        }
        return sb.append("- ").append(line).append('\n').toString();
    }

    private static String lastHeading(String text) {
        String last = null;
        for (String l : text.lines().toList()) {
            if (l.startsWith(HEADING)) {
                last = l.substring(HEADING.length()).strip();
            }
        }
        return last;
    }

    @Override
    public String load(MemoryScope scope) {
        String text = readFile(file(scope)).strip();
        if (text.length() <= MAX_LOAD_CHARS) {
            return text;
        }
        int start = text.length() - MAX_LOAD_CHARS;
        if (text.charAt(start - 1) == '\n') {
            return text.substring(start); // the cut falls exactly on a line start
        }
        String tail = text.substring(start);
        int cut = tail.indexOf('\n');
        return cut < 0 ? tail : tail.substring(cut + 1);
    }

    @Override
    public List<String> recall(MemoryScope scope, String query, RecallMode mode) {
        if (mode != RecallMode.KEYWORD) {
            throw new UnsupportedOperationException(
                    "only KEYWORD recall exists in the core phase; " + mode + " is an extension");
        }
        List<String> hits = new ArrayList<>();
        if (query == null || query.isBlank()) {
            return hits;
        }
        String needle = query.strip().toLowerCase(Locale.ROOT);
        String date = null;
        for (String line : readFile(file(scope)).lines().toList()) {
            if (line.startsWith(HEADING)) {
                date = line.substring(HEADING.length()).strip();
            } else if (line.toLowerCase(Locale.ROOT).contains(needle)) {
                String text = line.startsWith("- ") ? line.substring(2) : line.strip();
                hits.add(date == null ? text : date + ": " + text);
            }
        }
        return hits;
    }

    /**
     * Nothing to do: the file belongs to the user and is never cut on disk; {@link #load} returns
     * only its last {@value #MAX_LOAD_CHARS} characters.
     */
    @Override
    public void truncateIfNeeded(MemoryScope scope) {
        // intentionally empty, see Javadoc
    }

    private Path file(MemoryScope scope) {
        if (!PROFILE.matcher(scope.profile()).matches()) {
            throw new IllegalArgumentException(
                    "invalid profile name for memory: " + scope.profile());
        }
        Path file =
                root.resolve(scope.profile())
                        .resolve(userKey(scope.user()))
                        .resolve(FILE)
                        .normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("memory path escapes the memory directory");
        }
        return file;
    }

    /**
     * Directory name of a user, unique even on case-insensitive file systems: the id itself when it
     * has no upper-case letter, else the lower-cased id + {@code ~} + the first 8 hex digits of the
     * id's SHA-256 ({@code ~} is not allowed in ids, so it never collides with a real one).
     */
    static String userKey(UserId user) {
        String id = user.value();
        if (id.equals(id.toLowerCase(Locale.ROOT))) {
            return id;
        }
        try {
            byte[] hash =
                    MessageDigest.getInstance("SHA-256")
                            .digest(id.getBytes(StandardCharsets.UTF_8));
            return id.toLowerCase(Locale.ROOT) + "~" + HexFormat.of().formatHex(hash, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static String readFile(Path file) {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("could not read memory " + file, e);
        }
    }

    private static String read(FileChannel ch) throws IOException {
        long size = ch.size();
        if (size > MAX_FILE_BYTES) {
            throw new IOException("memory file is larger than " + MAX_FILE_BYTES + " bytes");
        }
        ByteBuffer buf = ByteBuffer.allocate((int) size);
        long pos = 0;
        while (buf.hasRemaining()) {
            int n = ch.read(buf, pos);
            if (n < 0) {
                break;
            }
            pos += n;
        }
        return new String(buf.array(), 0, buf.position(), StandardCharsets.UTF_8);
    }
}
