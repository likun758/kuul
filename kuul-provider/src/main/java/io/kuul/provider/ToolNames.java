package io.kuul.provider;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Tool names on the wire. OpenAI-compatible APIs only accept {@code ^[a-zA-Z0-9_-]+$}, but kuul
 * names MCP tools {@code <server>.<tool>}. Names are encoded when they go to the model ({@code .} →
 * {@code __}, any other disallowed character → {@code _}) and decoded when calls come back. Only
 * the provider adapter sees encoded names.
 */
final class ToolNames {

    private static final Pattern DISALLOWED = Pattern.compile("[^A-Za-z0-9_-]");

    private ToolNames() {}

    static String encode(String name) {
        return DISALLOWED.matcher(name.replace(".", "__")).replaceAll("_");
    }

    /** Encoded name → kuul name, for the names of one request. */
    static Map<String, String> decoder(Collection<String> names) {
        Map<String, String> out = new HashMap<>();
        for (String n : names) {
            out.putIfAbsent(encode(n), n);
        }
        return out;
    }
}
