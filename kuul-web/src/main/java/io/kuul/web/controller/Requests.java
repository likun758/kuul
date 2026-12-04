package io.kuul.web.controller;

import io.kuul.core.model.Message;
import io.kuul.core.model.UserId;
import io.kuul.web.ApiException;
import io.kuul.web.RequestAttributes;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;

/** Request validation shared by the controllers. */
final class Requests {

    private Requests() {}

    /** The given user id, validated, or the caller's key id when none is given. */
    static UserId userId(String given, HttpServletRequest request) {
        String value =
                given == null || given.isBlank()
                        ? (String) request.getAttribute(RequestAttributes.ACTOR)
                        : given;
        if (value == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_USER_ID", "userId is missing");
        }
        try {
            UserId id = UserId.of(value);
            request.setAttribute(RequestAttributes.USER_ID, id.value());
            return id;
        } catch (IllegalArgumentException e) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_USER_ID",
                    "userId must match [A-Za-z0-9._@-]{1,64} and not be . or ..",
                    e);
        }
    }

    /** A non-empty message of at most 32KB. */
    static String message(String message) {
        if (message == null || message.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "message is empty");
        }
        if (message.getBytes(StandardCharsets.UTF_8).length > Message.MAX_USER_CONTENT_BYTES) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "MESSAGE_TOO_LARGE",
                    "message exceeds " + Message.MAX_USER_CONTENT_BYTES + " bytes");
        }
        return message;
    }
}
