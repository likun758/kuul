package io.kuul.core.engine;

import io.kuul.core.model.ToolResult;
import java.util.regex.Pattern;

/**
 * Wraps tool output in fixed delimiters before it goes back to the model, so untrusted output is
 * clearly separated from instructions (FR-012). Delimiter text inside the output is escaped, so the
 * output cannot close the fence early or forge a new one.
 */
public final class ToolOutputFence {

    static final String OPEN = "<<<TOOL_OUTPUT";
    static final String CLOSE = "<<<END_TOOL_OUTPUT>>>";

    private static final Pattern MARKER = Pattern.compile("<<<(?=(END_)?TOOL_OUTPUT)");
    private static final Pattern UNSAFE_NAME = Pattern.compile("[^A-Za-z0-9._-]");

    private ToolOutputFence() {}

    public static String wrap(String toolName, ToolResult result) {
        String body =
                result.status() == ToolResult.Status.OK
                        ? result.content()
                        : "error: " + (result.error() == null ? "" : result.error());
        return OPEN
                + " name="
                + UNSAFE_NAME.matcher(toolName).replaceAll("_")
                + " status="
                + result.status()
                + ">>>\n"
                + MARKER.matcher(body).replaceAll("<\\\\<<")
                + "\n"
                + CLOSE;
    }
}
