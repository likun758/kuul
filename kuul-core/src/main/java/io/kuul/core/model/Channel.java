package io.kuul.core.model;

import java.util.Locale;

/** Where a session comes from. Stored lower-case ({@code cli} / {@code rest}). */
public enum Channel {
    CLI,
    REST;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Channel fromId(String id) {
        for (Channel c : values()) {
            if (c.id().equals(id)) {
                return c;
            }
        }
        throw new IllegalArgumentException("unknown channel: " + id);
    }
}
