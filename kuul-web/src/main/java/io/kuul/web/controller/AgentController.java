package io.kuul.web.controller;

import io.kuul.core.agent.AgentException;
import io.kuul.core.agent.AgentService;
import io.kuul.core.agent.ProfileCatalog;
import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.Channel;
import io.kuul.core.model.Profile;
import io.kuul.core.model.Session;
import io.kuul.core.model.UserId;
import io.kuul.core.session.SessionStore;
import io.kuul.web.RequestAttributes;
import io.kuul.web.WebMapping;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** One-shot agent calls: a fresh session per call, archived as soon as it ends. */
@RestController
public class AgentController {

    /** Body of {@code POST /agents/{name}/invoke}. */
    public record Invoke(String message, String userId) {}

    private final SessionStore sessions;
    private final AgentService agent;
    private final ProfileCatalog profiles;

    public AgentController(SessionStore sessions, AgentService agent, ProfileCatalog profiles) {
        this.sessions = sessions;
        this.agent = agent;
        this.profiles = profiles;
    }

    @PostMapping("/api/v1/agents/{name}/invoke")
    public Map<String, Object> invoke(
            @PathVariable String name, @RequestBody Invoke body, HttpServletRequest request) {
        String message = Requests.message(body.message());
        UserId user = Requests.userId(body.userId(), request);
        Profile profile =
                profiles.find(name)
                        .filter(p -> p.channels().contains(Channel.REST.id()))
                        .orElseThrow(() ->
                                new AgentException(
                                        AgentException.Code.PROFILE_NOT_FOUND,
                                        "no profile '" + name + "' on the rest channel"));
        request.setAttribute(RequestAttributes.PROFILE, profile.name());
        Session session = sessions.create(profile.name(), Channel.REST, user);
        String actor = (String) request.getAttribute(RequestAttributes.ACTOR);
        try {
            return WebMapping.agentResponse(
                    agent.process(
                            new AgentRequest(
                                    profile.name(),
                                    session.sessionId(),
                                    Channel.REST,
                                    user,
                                    actor == null ? user.value() : actor,
                                    message)));
        } finally {
            sessions.archive(session.sessionId());
        }
    }
}
