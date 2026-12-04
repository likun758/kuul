package io.kuul.web;

import io.kuul.core.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request a trace id: in the MDC (so every log line carries it), as a request
 * attribute, and in the {@code X-Trace-Id} response header. The agent turn reuses it.
 */
public final class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Trace-Id";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try (TraceContext.Scope scope = TraceContext.open(TraceContext.newTraceId())) {
            request.setAttribute(RequestAttributes.TRACE_ID, scope.traceId());
            response.setHeader(HEADER, scope.traceId());
            chain.doFilter(request, response);
        }
    }
}
