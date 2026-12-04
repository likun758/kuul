package io.kuul.tool.mcp.testserver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;

/** What both test servers do, independent of the protocol version. */
final class TestServerTools {

    static final String LIST_SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"repo\":{\"type\":\"string\"}}}";
    static final String POST_SCHEMA =
            "{\"type\":\"object\",\"required\":[\"channel\",\"text\"],\"properties\":{"
                    + "\"channel\":{\"type\":\"string\"},\"text\":{\"type\":\"string\"}}}";

    private TestServerTools() {}

    static String listPullRequests(String flavor) {
        return "["
                + flavor
                + "] PR #12 Fix login timeout (alice)\n"
                + "["
                + flavor
                + "] PR #15 Add audit export (bob)"
                + (System.getenv("KUUL_TEST_SENTINEL") == null ? "" : "\n[env leaked to server]");
    }

    /** Appends the message to the file named by TESTSRV_OUT, so tests can see it arrived. */
    static String postMessage(Map<String, Object> args) {
        String line = args.get("channel") + ": " + args.get("text") + "\n";
        String out = System.getenv("TESTSRV_OUT");
        if (out != null) {
            try {
                Files.writeString(
                        Path.of(out),
                        line,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return "posted to " + args.get("channel");
    }
}
