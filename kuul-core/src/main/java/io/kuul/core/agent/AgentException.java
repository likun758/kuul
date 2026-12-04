package io.kuul.core.agent;

/**
 * A request that cannot start. {@link #code()} is the stable error code channels report (REST maps
 * it to an HTTP status, rest-api.md).
 */
public class AgentException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Stable error codes. */
    public enum Code {
        PROFILE_NOT_FOUND,
        SESSION_NOT_FOUND,
        SESSION_ARCHIVED,
        SESSION_BUSY,
        INVALID_REQUEST
    }

    private final Code code;

    public AgentException(Code code, String message) {
        this(code, message, null);
    }

    public AgentException(Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
