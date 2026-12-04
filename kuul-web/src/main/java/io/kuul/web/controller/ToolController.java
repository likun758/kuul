package io.kuul.web.controller;

import io.kuul.core.agent.AgentException;
import io.kuul.core.agent.ProfileCatalog;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.PolicyGuard;
import io.kuul.core.tool.ToolRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /tools[?profile=p]}: all tools, or those the profile is granted. */
@RestController
public class ToolController {

    private final ToolRegistry tools;
    private final PolicyGuard policy;
    private final ProfileCatalog profiles;

    public ToolController(ToolRegistry tools, PolicyGuard policy, ProfileCatalog profiles) {
        this.tools = tools;
        this.policy = policy;
        this.profiles = profiles;
    }

    @GetMapping("/api/v1/tools")
    public List<Map<String, Object>> list(@RequestParam(required = false) String profile) {
        if (profile == null) {
            return tools.all().stream().map(ToolController::summary).toList();
        }
        Profile p =
                profiles.find(profile)
                        .orElseThrow(() ->
                                new AgentException(
                                        AgentException.Code.PROFILE_NOT_FOUND,
                                        "no profile '" + profile + "'"));
        return tools.all().stream()
                .filter(t -> policy.check(p, t).allowed())
                .map(ToolController::summary)
                .toList();
    }

    private static Map<String, Object> summary(ToolSpec t) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", t.name());
        out.put("description", t.description());
        out.put("risk", t.risk().name());
        out.put("source", t.source().name().toLowerCase(Locale.ROOT));
        return out;
    }
}
