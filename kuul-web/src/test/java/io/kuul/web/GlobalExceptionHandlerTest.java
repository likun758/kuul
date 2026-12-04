package io.kuul.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.agent.AgentException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void agentErrorsMapToTheirStatus() {
        assertThat(
                        handler.agent(new AgentException(AgentException.Code.SESSION_BUSY, "b"))
                                .getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(
                        handler.agent(new AgentException(AgentException.Code.SESSION_ARCHIVED, "a"))
                                .getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(
                        handler.agent(new AgentException(AgentException.Code.INVALID_REQUEST, "i"))
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void unexpectedErrorsNeverLeakDetails() {
        ResponseEntity<ErrorResponse> r =
                handler.unexpected(new IllegalStateException("password=hunter2 at Foo.java:12"));

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        ErrorResponse body = r.getBody();
        assertThat(body.code()).isEqualTo("INTERNAL_ERROR");
        assertThat(body.message()).doesNotContain("hunter2").doesNotContain("Foo.java");
        assertThat(Instant.parse(body.timestamp())).isNotNull();
        assertThat(body.traceId()).isNotNull();
    }
}
