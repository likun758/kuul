package io.kuul.web.controller;

import io.kuul.core.model.Profile;
import io.kuul.governance.profile.ProfileRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /profiles}: the profiles that loaded successfully. */
@RestController
public class ProfileController {

    private final ProfileRegistry profiles;

    public ProfileController(ProfileRegistry profiles) {
        this.profiles = profiles;
    }

    @GetMapping("/api/v1/profiles")
    public List<Map<String, Object>> list() {
        return profiles.names().stream()
                .sorted()
                .map(n -> profiles.find(n).orElseThrow())
                .map(ProfileController::summary)
                .toList();
    }

    private static Map<String, Object> summary(Profile p) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", p.name());
        out.put("description", p.identity() == null ? null : p.identity().description());
        out.put("provider", p.provider().name());
        out.put("tools", p.tools());
        out.put("skills", p.skills());
        return out;
    }
}
