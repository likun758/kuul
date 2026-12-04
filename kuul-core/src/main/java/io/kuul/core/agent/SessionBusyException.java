package io.kuul.core.agent;

/** Another message of the same session is still being processed; fail fast, never queue. */
public class SessionBusyException extends AgentException {

    private static final long serialVersionUID = 1L;

    public SessionBusyException(String sessionId) {
        super(Code.SESSION_BUSY, "session " + sessionId + " is processing another message");
    }
}
