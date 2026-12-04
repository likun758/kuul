package io.kuul.web.controller;

import io.kuul.governance.profile.ProfileRegistry;
import io.kuul.web.HealthService;
import io.kuul.web.SystemInfo;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /health} (open, cached 30 s) and {@code GET /info}. */
@RestController
public class SystemController {

    private final HealthService health;
    private final SystemInfo info;
    private final ProfileRegistry profiles;

    public SystemController(HealthService health, SystemInfo info, ProfileRegistry profiles) {
        this.health = health;
        this.info = info;
        this.profiles = profiles;
    }

    @GetMapping("/api/v1/health")
    public ResponseEntity<Map<String, Object>> health() {
        HealthService.Health h = health.check();
        Map<String, Object> checks = new LinkedHashMap<>();
        checks.put("database", h.database());
        checks.put("providers", h.providers());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", h.up() ? "UP" : "DOWN");
        out.put("checks", checks);
        return ResponseEntity.status(h.up() ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .body(out);
    }

    @GetMapping("/api/v1/info")
    public Map<String, Object> info() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", info.version());
        out.put("profilesLoaded", profiles.names().size());
        out.put("mcpServers", info.mcpServers().get());
        return out;
    }
}
