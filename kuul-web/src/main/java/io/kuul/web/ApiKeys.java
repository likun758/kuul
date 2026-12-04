package io.kuul.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * The API keys from {@code KUUL_API_KEYS} (comma-separated). A presented key is compared with every
 * configured key in constant time ({@link MessageDigest#isEqual}); only its id {@code key-<sha256
 * first 8 hex>} is ever logged or audited, never the key.
 */
public final class ApiKeys {

    private final List<byte[]> keys = new ArrayList<>();

    public ApiKeys(String commaSeparated) {
        if (commaSeparated != null) {
            for (String k : commaSeparated.split(",")) {
                if (!k.isBlank()) {
                    keys.add(k.strip().getBytes(StandardCharsets.UTF_8));
                }
            }
        }
    }

    /** Keys from the {@code KUUL_API_KEYS} environment variable. */
    public static ApiKeys fromEnvironment() {
        return new ApiKeys(System.getenv("KUUL_API_KEYS"));
    }

    public boolean isEmpty() {
        return keys.isEmpty();
    }

    /** The key's id when it is one of the configured keys. */
    public Optional<String> match(String presented) {
        if (presented == null || presented.isEmpty()) {
            return Optional.empty();
        }
        byte[] p = presented.getBytes(StandardCharsets.UTF_8);
        boolean found = false;
        for (byte[] k : keys) {
            // no early exit: every key is compared
            found |= MessageDigest.isEqual(k, p);
        }
        return found ? Optional.of(keyId(presented)) : Optional.empty();
    }

    /** {@code key-} + the first 8 hex digits of the key's SHA-256. */
    public static String keyId(String key) {
        try {
            byte[] hash =
                    MessageDigest.getInstance("SHA-256")
                            .digest(key.getBytes(StandardCharsets.UTF_8));
            return "key-" + HexFormat.of().formatHex(hash, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
