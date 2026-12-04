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
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Sessions over REST: create, send messages, read, archive (rest-api.md). */
@RestController
@RequestMapping("/api/v1/sessions")
public class SessionController {

    static final int MAX_MESSAGES = 100;

    /** Body of {@code POST /sessions}. */
    public record CreateSession(String profile, String userId) {}

    /** Body of {@code POST /sessions/{id}/messages}. */
    public record SendMessage(String message) {}

    private final SessionStore sessions;
    private final AgentService agent;
    private final ProfileCatalog profiles;

    public SessionController(SessionStore sessions, AgentService agent, ProfileCatalog profiles) {
        this.sessions = sessions;
        this.agent = agent;
        this.profiles = profiles;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@RequestBody CreateSession body, HttpServletRequest request) {
        UserId user = Requests.userId(body.userId(), request);
        Profile profile = restProfile(body.profile(), request);
        return WebMapping.sessionSummary(sessions.create(profile.name(), Channel.REST, user));
    }

    @PostMapping("/{id}/messages")
    public Map<String, Object> send(
            @PathVariable String id, @RequestBody SendMessage body, HttpServletRequest request) {
        String message = Requests.message(body.message());
        Session session = active(id, request);
        String actor = (String) request.getAttribute(RequestAttributes.ACTOR);
        return WebMapping.agentResponse(
                agent.process(
                        new AgentRequest(
                                session.profileName(),
                                session.sessionId(),
                                Channel.REST,
                                session.userId(),
                                actor == null ? session.userId().value() : actor,
                                message)));
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable String id, HttpServletRequest request) {
        Session s = existing(id, request);
        return WebMapping.sessionDetail(s, MAX_MESSAGES);
    }

    /** Archives the session; repeating it is harmless. */
    @DeleteMapping("/{id}")
    public Map<String, Object> archive(@PathVariable String id, HttpServletRequest request) {
        existing(id, request);
        sessions.archive(id);
        Session s = existing(id, request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", s.sessionId());
        out.put("status", "archived");
        out.put("archivedAt", s.archivedAt() == null ? null : s.archivedAt().toString());
        return out;
    }

    private Profile restProfile(String name, HttpServletRequest request) {
        Profile p =
                profiles.find(name == null ? "" : name)
                        .filter(found -> found.channels().contains(Channel.REST.id()))
                        .orElseThrow(() ->
                                new AgentException(
                                        AgentException.Code.PROFILE_NOT_FOUND,
                                        "no profile '" + name + "' on the rest channel"));
        request.setAttribute(RequestAttributes.PROFILE, p.name());
        return p;
    }

    private Session existing(String id, HttpServletRequest request) {
        // REST addresses REST sessions only; a CLI conversation is not reachable by id
        Session s =
                sessions.find(id)
                        .filter(found -> found.channel() == Channel.REST)
                        .orElseThrow(() ->
                                new AgentException(
                                        AgentException.Code.SESSION_NOT_FOUND, "no session " + id));
        request.setAttribute(RequestAttributes.PROFILE, s.profileName());
        request.setAttribute(RequestAttributes.USER_ID, s.userId().value());
        return s;
    }

    private Session active(String id, HttpServletRequest request) {
        Session s = existing(id, request);
        if (s.status() != Session.Status.ACTIVE) {
            throw new AgentException(
                    AgentException.Code.SESSION_ARCHIVED, "session " + id + " is archived");
        }
        return s;
    }
}
