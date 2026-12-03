package io.kuul.core.model;

import java.util.regex.Pattern;

/**
 * End-user id. It becomes a directory name under {@code memory/<profile>/}, so unsafe values are
 * rejected, never escaped: escaping could map two different ids to the same directory.
 *
 * @param value the validated id
 */
public record UserId(String value) {

    private static final Pattern ALLOWED = Pattern.compile("[A-Za-z0-9._@-]{1,64}");

    public UserId {
        if (value == null
                || !ALLOWED.matcher(value).matches()
                || ".".equals(value)
                || "..".equals(value)) {
            throw new IllegalArgumentException(
                    "invalid user id: must match [A-Za-z0-9._@-]{1,64} and not be '.' or '..'");
        }
    }

    public static UserId of(String value) {
        return new UserId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
