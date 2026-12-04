package io.kuul.web;

import java.time.Duration;
import java.util.List;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/**
 * CORS for {@code /api/**}, off unless {@code server.cors.allowed_origins} lists origins. Runs
 * before {@link ApiKeyFilter}: a preflight is answered here (it carries no key), an origin not
 * listed gets 403, and actual requests continue to authentication as usual.
 */
public final class CorsSupport {

    private CorsSupport() {}

    /** The filter for the exact {@code origins}; they must not be empty. */
    public static CorsFilter filter(List<String> origins) {
        if (origins.isEmpty()) {
            throw new IllegalArgumentException("no CORS origins: CORS stays off");
        }
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(List.copyOf(origins));
        cors.setAllowedMethods(List.of("GET", "POST", "DELETE"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", TraceIdFilter.HEADER));
        cors.setExposedHeaders(List.of(TraceIdFilter.HEADER));
        cors.setAllowCredentials(false);
        cors.setMaxAge(Duration.ofMinutes(30));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return new CorsFilter(source);
    }
}
