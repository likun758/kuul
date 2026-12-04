package io.kuul.governance.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Resolves secret placeholders in a parsed configuration tree (contracts/config-schemas.md "密钥规则"):
 *
 * <ul>
 *   <li>{@code ${ENV_NAME}} → environment variable;
 *   <li>{@code ${file:/path}} → file content without trailing newlines; relative paths resolve
 *       against the config file's directory;
 *   <li>a sensitive key ({@code api_key}, {@code token}, {@code secret}, {@code password}) must
 *       hold exactly one placeholder, never a plain value.
 * </ul>
 *
 * Error messages name the file, the JSON Pointer and the variable or file, never the value.
 */
public final class SecretResolver {

    private static final Pattern SENSITIVE_KEY =
            Pattern.compile("(?i).*(api[_-]?key|token|secret|password).*");

    /** Credential headers: the value may wrap a placeholder ("Bearer ${T}") but must have one. */
    private static final Pattern CREDENTIAL_HEADER =
            Pattern.compile("(?i)(proxy-)?authorization|cookie");

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\$\\{(?:file:([^}]+)|([A-Za-z_][A-Za-z0-9_]*))}");

    private final UnaryOperator<String> env;
    private final Path baseDir;

    /**
     * @param env environment lookup ({@code System::getenv} in production)
     * @param baseDir directory relative {@code ${file:...}} paths resolve against
     */
    public SecretResolver(UnaryOperator<String> env, Path baseDir) {
        this.env = env;
        this.baseDir = baseDir;
    }

    /** Returns a resolved copy of {@code root}; {@code root} itself is not modified. */
    public JsonNode resolve(JsonNode root, String fileName) {
        JsonNode copy = root.deepCopy();
        return walk(copy, "", null, fileName);
    }

    private JsonNode walk(JsonNode node, String pointer, String key, String fileName) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            for (Map.Entry<String, JsonNode> e : object.properties()) {
                String childPointer = pointer + "/" + escape(e.getKey());
                object.set(e.getKey(), walk(e.getValue(), childPointer, e.getKey(), fileName));
            }
            return object;
        }
        if (node.isArray()) {
            ArrayNode array = (ArrayNode) node;
            for (int i = 0; i < array.size(); i++) {
                array.set(i, walk(array.get(i), pointer + "/" + i, key, fileName));
            }
            return array;
        }
        if (node.isString()) {
            return JsonNodeFactory.instance.stringNode(
                    resolveString(node.stringValue(), pointer, key, fileName));
        }
        // numbers and booleans are never secrets (e.g. max_tokens: 1000), so only strings are
        // checked
        return node;
    }

    private String resolveString(String value, String pointer, String key, String fileName) {
        boolean sensitive = key != null && SENSITIVE_KEY.matcher(key).matches();
        if (sensitive && !PLACEHOLDER.matcher(value.strip()).matches()) {
            throw plaintext(fileName, pointer);
        }
        boolean credential = key != null && CREDENTIAL_HEADER.matcher(key).matches();
        if (credential && !PLACEHOLDER.matcher(value).find()) {
            throw plaintext(fileName, pointer);
        }
        Matcher m = PLACEHOLDER.matcher(value);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String replacement =
                    m.group(1) != null
                            ? readFile(m.group(1).strip(), pointer, fileName)
                            : readEnv(m.group(2), pointer, fileName);
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }

    private String readEnv(String name, String pointer, String fileName) {
        String value = env.apply(name);
        if (value == null || value.isEmpty()) {
            throw new ConfigException(
                    fileName,
                    pointer,
                    "environment variable "
                            + name
                            + " is not set — export it before starting kuul");
        }
        return value;
    }

    private String readFile(String path, String pointer, String fileName) {
        Path file = baseDir.resolve(path).normalize();
        try {
            String content = Files.readString(file, StandardCharsets.UTF_8);
            return content.replaceAll("[\\r\\n]+$", "");
        } catch (IOException e) {
            throw new ConfigException(
                    fileName,
                    pointer,
                    "cannot read secret file " + file + " (" + e.getMessage() + ")",
                    e);
        }
    }

    private static ConfigException plaintext(String fileName, String pointer) {
        return new ConfigException(
                fileName,
                pointer,
                "secrets must not be written in plain text — use ${ENV_NAME} or ${file:/path}");
    }

    private static String escape(String key) {
        return key.replace("~", "~0").replace("/", "~1");
    }
}
