package io.kuul.tool.mcp;

/** The connection to an MCP server failed or broke; the service reconnects in the background. */
public class McpConnectionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** True when a tool call broke after it was sent: it may have run on the server. */
    private final boolean maybeExecuted;

    public McpConnectionException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public McpConnectionException(String message, Throwable cause, boolean maybeExecuted) {
        super(message, cause);
        this.maybeExecuted = maybeExecuted;
    }

    public boolean maybeExecuted() {
        return maybeExecuted;
    }
}
