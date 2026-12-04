package io.kuul.web;

import io.kuul.core.TraceContext;
import io.kuul.core.agent.AgentException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Every error as {@code {code, message, traceId, timestamp}}; stack traces never leave. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> api(ApiException e) {
        return body(e.status(), e.code(), e.getMessage());
    }

    @ExceptionHandler(AgentException.class)
    public ResponseEntity<ErrorResponse> agent(AgentException e) {
        HttpStatus status =
                switch (e.code()) {
                    case PROFILE_NOT_FOUND, SESSION_NOT_FOUND, SESSION_ARCHIVED ->
                            HttpStatus.NOT_FOUND;
                    case SESSION_BUSY -> HttpStatus.CONFLICT;
                    case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
                };
        return body(status, e.code().name(), e.getMessage());
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MissingServletRequestParameterException.class
    })
    public ResponseEntity<ErrorResponse> badRequest(Exception e) {
        return body(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "the request is not valid");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> unexpected(Exception e) {
        if (e instanceof org.springframework.web.ErrorResponse framework) {
            return framework(framework.getStatusCode().value());
        }
        LOG.error("unexpected error: {}", e.getClass().getSimpleName(), e);
        return body(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "unexpected error; see the trace id");
    }

    /** Spring's own request errors (404, 405, 415, ...) keep their status. */
    private static ResponseEntity<ErrorResponse> framework(int status) {
        String code =
                switch (status) {
                    case 404 -> "NOT_FOUND";
                    case 405 -> "METHOD_NOT_ALLOWED";
                    case 415 -> "UNSUPPORTED_MEDIA_TYPE";
                    default -> "INVALID_REQUEST";
                };
        HttpStatus http = HttpStatus.resolve(status);
        return body(
                http == null ? HttpStatus.BAD_REQUEST : http,
                code,
                "the request is not valid: " + code.toLowerCase(java.util.Locale.ROOT));
    }

    private static ResponseEntity<ErrorResponse> body(HttpStatus status, String code, String msg) {
        return ResponseEntity.status(status)
                .body(ErrorResponse.of(code, msg, TraceContext.current().orElse("none")));
    }
}
