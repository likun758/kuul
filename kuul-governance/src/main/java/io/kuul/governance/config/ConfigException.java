package io.kuul.governance.config;

/**
 * A configuration file cannot be used. The message always names the file and, when known, the JSON
 * Pointer of the offending field, so the user can fix it without guessing. It never contains a
 * secret value.
 */
public class ConfigException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String file;
    private final String pointer;

    public ConfigException(String file, String pointer, String detail, Throwable cause) {
        super(format(file, pointer, detail), cause);
        this.file = file;
        this.pointer = pointer;
    }

    public ConfigException(String file, String pointer, String detail) {
        this(file, pointer, detail, null);
    }

    private static String format(String file, String pointer, String detail) {
        return pointer == null || pointer.isEmpty()
                ? file + ": " + detail
                : file + " (" + pointer + "): " + detail;
    }

    public String file() {
        return file;
    }

    public String pointer() {
        return pointer;
    }
}
