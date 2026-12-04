package io.kuul.web;

import io.kuul.core.audit.AuditEvent;
import io.kuul.core.audit.AuditSink;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bearer-key authentication for everything except {@code GET /api/v1/health}, and one {@code
 * api_access} audit event per request after the response (FR-031): {@code unauthorized} when the
 * key is missing or wrong, {@code ok} for 2xx, {@code error} for 4xx / 5xx.
 */
public final class ApiKeyFilter extends OncePerRequestFilter {

    public static final String HEALTH = "/api/v1/health";

    private static final Logger LOG = LoggerFactory.getLogger(ApiKeyFilter.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BEARER = "Bearer ";

    private final ApiKeys keys;
    private final AuditSink audit;

    public ApiKeyFilter(ApiKeys keys, AuditSink audit) {
        this.keys = keys;
        this.audit = audit;
        if (keys.isEmpty()) {
            LOG.warn("KUUL_API_KEYS is not set: every API request except /health will get 401");
        }
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (HEALTH.equals(path)) {
            chain.doFilter(request, response);
            return;
        }
        String header = request.getHeader("Authorization");
        Optional<String> keyId =
                header != null && header.startsWith(BEARER)
                        ? keys.match(header.substring(BEARER.length()).strip())
                        : Optional.empty();
        if (keyId.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter()
                    .write(
                            JSON.writeValueAsString(
                                    ErrorResponse.of(
                                            "UNAUTHORIZED",
                                            "missing or invalid API key",
                                            traceId(request))));
            write(request, "anonymous", 401, "unauthorized");
            return;
        }
        request.setAttribute(RequestAttributes.ACTOR, keyId.get());
        try {
            chain.doFilter(request, response);
        } finally {
            int status = response.getStatus();
            write(request, keyId.get(), status, status < 400 ? "ok" : "error");
        }
    }

    private void write(HttpServletRequest request, String actor, int status, String outcome) {
        try {
            audit.write(
                    new AuditEvent(
                            traceId(request),
                            Instant.now(),
                            actor,
                            (String) request.getAttribute(RequestAttributes.USER_ID),
                            null,
                            (String) request.getAttribute(RequestAttributes.PROFILE),
                            AuditEvent.Action.API_ACCESS,
                            request.getRequestURI(),
                            request.getMethod() + " " + request.getRequestURI() + " → " + status,
                            outcome));
        } catch (RuntimeException e) {
            LOG.error("could not audit API access: {}", e.getClass().getSimpleName());
        }
    }

    private static String traceId(HttpServletRequest request) {
        Object id = request.getAttribute(RequestAttributes.TRACE_ID);
        return id == null ? "none" : id.toString();
    }
}
