package io.kuul.governance.profile;

import io.kuul.core.agent.ProfileCatalog;
import io.kuul.core.model.Profile;
import io.kuul.governance.config.ConfigException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * All valid profiles by name. A profile that fails validation is not registered; its error (file +
 * field pointer) is kept and logged, and the other profiles still load.
 */
public final class ProfileRegistry implements ProfileCatalog {

    private static final Logger LOG = LoggerFactory.getLogger(ProfileRegistry.class);

    private final Map<String, Profile> profiles;
    private final List<ConfigException> errors;

    public ProfileRegistry(Map<String, Profile> profiles, List<ConfigException> errors) {
        this.profiles = Collections.unmodifiableMap(new LinkedHashMap<>(profiles));
        this.errors = List.copyOf(errors);
    }

    /** Loads every file in {@code profiles/}. */
    public static ProfileRegistry load(ProfileLoader loader) {
        Map<String, Profile> ok = new LinkedHashMap<>();
        List<ConfigException> failed = new ArrayList<>();
        for (Path file : loader.files()) {
            try {
                Profile p = loader.load(file);
                ok.put(p.name(), p);
            } catch (ConfigException e) {
                LOG.error("profile not loaded: {}", e.getMessage());
                failed.add(e);
            }
        }
        return new ProfileRegistry(ok, failed);
    }

    @Override
    public Optional<Profile> find(String name) {
        return Optional.ofNullable(profiles.get(name));
    }

    public Set<String> names() {
        return profiles.keySet();
    }

    /** Profiles that failed validation. */
    public List<ConfigException> errors() {
        return errors;
    }
}
