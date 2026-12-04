package io.kuul.core.agent;

import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.AgentResponse;

/** The shared entry point of the CLI and REST channels: one user turn in, one answer out. */
public interface AgentService {

    /**
     * Processes one user message.
     *
     * @throws AgentException when the request cannot start (unknown profile, session busy, ...)
     */
    AgentResponse process(AgentRequest request);
}
