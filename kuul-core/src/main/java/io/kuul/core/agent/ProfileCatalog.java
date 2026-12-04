package io.kuul.core.agent;

import io.kuul.core.model.Profile;
import java.util.Optional;

/** Looks up validated profiles by name; kuul-governance's {@code ProfileRegistry} implements it. */
public interface ProfileCatalog {

    Optional<Profile> find(String name);
}
