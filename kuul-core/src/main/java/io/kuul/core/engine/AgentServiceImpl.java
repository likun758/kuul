package io.kuul.core.engine;

import io.kuul.core.CallContext;
import io.kuul.core.TraceContext;
import io.kuul.core.agent.AgentException;
import io.kuul.core.agent.AgentService;
import io.kuul.core.agent.ProfileCatalog;
import io.kuul.core.memory.MemoryService;
import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Message;
import io.kuul.core.model.Profile;
import io.kuul.core.model.Session;
import io.kuul.core.session.SessionLocks;
import io.kuul.core.session.SessionStore;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs one user turn: new trace id → profile → session (reuse the active one or create it) →
 * session lock → save the user message → memory context → prompt → ReAct loop, saving every new
 * message as it appears (FR-013).
 */
public final class AgentServiceImpl implements AgentService {

    private static final Logger LOG = LoggerFactory.getLogger(AgentServiceImpl.class);

    private final ProfileCatalog profiles;
    private final SessionStore sessions;
    private final SessionLocks locks;
    private final MemoryService memory;
    private final ContextLoader context;
    private final PromptBuilder prompts;
    private final ReActLoop loop;
    private final Duration deadline;
    private final ReentrantLock sessionCreation = new ReentrantLock();

    public AgentServiceImpl(
            ProfileCatalog profiles,
            SessionStore sessions,
            SessionLocks locks,
            MemoryService memory,
            ContextLoader context,
            PromptBuilder prompts,
            ReActLoop loop,
            Duration deadline) {
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.memory = Objects.requireNonNull(memory, "memory");
        this.context = Objects.requireNonNull(context, "context");
        this.prompts = Objects.requireNonNull(prompts, "prompts");
        this.loop = Objects.requireNonNull(loop, "loop");
        this.deadline = Objects.requireNonNull(deadline, "deadline");
    }

    @Override
    public AgentResponse process(AgentRequest request) {
        // one trace id per request: reuse the caller's (e.g. the REST request's), else start one
        try (TraceContext.Scope scope =
                TraceContext.open(TraceContext.current().orElseGet(TraceContext::newTraceId))) {
            Message userMessage;
            try {
                userMessage = Message.user(request.message());
            } catch (IllegalArgumentException e) {
                throw new AgentException(AgentException.Code.INVALID_REQUEST, e.getMessage(), e);
            }
            Profile profile = profile(request);
            Session session = session(request, profile);
            try (SessionLocks.Lease ignored = locks.acquire(session.sessionId())) {
                String sessionId = session.sessionId();
                LOG.info(
                        "turn for profile {} on {} session {}",
                        profile.name(),
                        request.channel().id(),
                        sessionId);
                // re-check under the lock: the session may have been archived meanwhile
                Session locked =
                        sessions.find(sessionId)
                                .orElseThrow(() ->
                                        new AgentException(
                                                AgentException.Code.SESSION_NOT_FOUND,
                                                "session " + sessionId + " disappeared"));
                if (locked.status() != Session.Status.ACTIVE) {
                    throw new AgentException(
                            AgentException.Code.SESSION_ARCHIVED,
                            "session " + sessionId + " is archived");
                }
                sessions.append(sessionId, List.of(userMessage));
                Session current = sessions.find(sessionId).orElse(locked);
                AgentPrompt prompt =
                        prompts.build(profile, context.load(profile), memory.context(current));
                CallContext ctx =
                        new CallContext(
                                scope.traceId(),
                                sessionId,
                                profile.name(),
                                request.actor(),
                                request.userId().value());
                return loop.run(
                        new ReActLoop.Run(profile, prompt, ctx, deadline),
                        messages -> sessions.append(sessionId, messages));
            }
        }
    }

    private Profile profile(AgentRequest request) {
        Profile profile =
                profiles.find(request.profile())
                        .orElseThrow(() ->
                                new AgentException(
                                        AgentException.Code.PROFILE_NOT_FOUND,
                                        "no valid profile named '" + request.profile() + "'"));
        if (!profile.channels().contains(request.channel().id())) {
            throw new AgentException(
                    AgentException.Code.PROFILE_NOT_FOUND,
                    "profile '"
                            + profile.name()
                            + "' is not exposed on channel "
                            + request.channel().id());
        }
        return profile;
    }

    private Session session(AgentRequest request, Profile profile) {
        if (request.sessionId() != null) {
            Session s =
                    sessions.find(request.sessionId())
                            .filter(found -> found.userId().equals(request.userId()))
                            .filter(found -> found.profileName().equals(profile.name()))
                            .orElseThrow(() ->
                                    new AgentException(
                                            AgentException.Code.SESSION_NOT_FOUND,
                                            "no session " + request.sessionId()));
            if (s.status() != Session.Status.ACTIVE) {
                throw new AgentException(
                        AgentException.Code.SESSION_ARCHIVED,
                        "session " + s.sessionId() + " is archived");
            }
            return s;
        }
        sessionCreation.lock();
        try {
            return sessions.findActive(request.channel(), request.userId(), profile.name())
                    .orElseGet(() ->
                            sessions.create(profile.name(), request.channel(), request.userId()));
        } finally {
            sessionCreation.unlock();
        }
    }
}
