package io.kuul.web.controller;

import io.kuul.core.agent.AgentException;
import io.kuul.core.agent.ProfileCatalog;
import io.kuul.core.memory.LongTermMemory;
import io.kuul.core.memory.MemoryScope;
import io.kuul.core.model.UserId;
import io.kuul.web.RequestAttributes;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /memory?profile=&userId=}: the MEMORY.md of one (profile, user). */
@RestController
public class MemoryController {

    private final LongTermMemory memory;
    private final ProfileCatalog profiles;

    public MemoryController(LongTermMemory memory, ProfileCatalog profiles) {
        this.memory = memory;
        this.profiles = profiles;
    }

    @GetMapping("/api/v1/memory")
    public Map<String, Object> get(
            @RequestParam String profile,
            @RequestParam(required = false) String userId,
            HttpServletRequest request) {
        UserId user = Requests.userId(userId, request);
        profiles.find(profile)
                .orElseThrow(() ->
                        new AgentException(
                                AgentException.Code.PROFILE_NOT_FOUND,
                                "no profile '" + profile + "'"));
        request.setAttribute(RequestAttributes.PROFILE, profile);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profile", profile);
        out.put("userId", user.value());
        out.put("content", memory.load(new MemoryScope(profile, user)));
        return out;
    }
}
