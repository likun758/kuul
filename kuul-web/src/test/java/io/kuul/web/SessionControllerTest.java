package io.kuul.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.kuul.core.agent.SessionBusyException;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Message;
import io.kuul.core.model.ToolResult;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SessionControllerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final WebFixture f = new WebFixture();
    private final MockMvc mvc = f.mvc();

    private ResultActions postJson(String path, String body) throws Exception {
        return mvc.perform(
                post(path)
                        .header("Authorization", WebFixture.AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body));
    }

    private String createSession(String userId) throws Exception {
        String body =
                postJson(
                                "/api/v1/sessions",
                                "{\"profile\":\"default\""
                                        + (userId == null ? "" : ",\"userId\":\"" + userId + "\"")
                                        + "}")
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return JSON.readTree(body).path("sessionId").asString();
    }

    @Test
    void createSendGetAndArchive() throws Exception {
        f.agent =
                r -> {
                    f.sessions.append(
                            r.sessionId(),
                            List.of(
                                    Message.user(r.message()),
                                    Message.assistant("hi " + r.userId(), List.of())));
                    return new AgentResponse(
                            "hi " + r.userId(),
                            1,
                            List.of(
                                    new AgentResponse.ToolCallSummary(
                                            "http_get", ToolResult.Status.OK)),
                            "t-1",
                            AgentResponse.StopReason.FINAL_ANSWER);
                };
        String id = createSession("alice");

        postJson("/api/v1/sessions/" + id + "/messages", "{\"message\":\"hello\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("hi alice"))
                .andExpect(jsonPath("$.stopReason").value("FINAL_ANSWER"))
                .andExpect(jsonPath("$.toolCalls[0].status").value("completed"));
        mvc.perform(get("/api/v1/sessions/" + id).header("Authorization", WebFixture.AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("alice"))
                .andExpect(jsonPath("$.status").value("active"))
                .andExpect(jsonPath("$.messages.length()").value(2));
        for (int i = 0; i < 2; i++) { // idempotent
            mvc.perform(delete("/api/v1/sessions/" + id).header("Authorization", WebFixture.AUTH))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("archived"))
                    .andExpect(jsonPath("$.archivedAt").isNotEmpty());
        }
        postJson("/api/v1/sessions/" + id + "/messages", "{\"message\":\"again\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_ARCHIVED"));
    }

    @Test
    void userIdDefaultsToTheKeyIdAndSeveralRestSessionsMayBeActive() throws Exception {
        String a = createSession(null);
        String b = createSession(null);

        assertThat(a).isNotEqualTo(b);
        JsonNode s =
                JSON.readTree(
                        mvc.perform(
                                        get("/api/v1/sessions/" + a)
                                                .header("Authorization", WebFixture.AUTH))
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(s.path("userId").asString()).isEqualTo(ApiKeys.keyId(WebFixture.KEY));
    }

    @Test
    void validationErrors() throws Exception {
        postJson("/api/v1/sessions", "{\"profile\":\"default\",\"userId\":\"../etc\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_USER_ID"));
        postJson("/api/v1/sessions", "{\"profile\":\"nope\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PROFILE_NOT_FOUND"));
        postJson("/api/v1/sessions", "{\"profile\":\"cli-only\"}").andExpect(status().isNotFound());
        postJson("/api/v1/sessions", "{not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        String id = createSession("alice");
        postJson(
                        "/api/v1/sessions/" + id + "/messages",
                        "{\"message\":\"" + "x".repeat(32 * 1024 + 1) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MESSAGE_TOO_LARGE"));
        postJson("/api/v1/sessions/missing/messages", "{\"message\":\"hi\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }

    @Test
    void busySessionIs409() throws Exception {
        f.agent =
                r -> {
                    throw new SessionBusyException(r.sessionId());
                };
        String id = createSession("alice");

        postJson("/api/v1/sessions/" + id + "/messages", "{\"message\":\"hi\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SESSION_BUSY"));
    }

    @Test
    void providerErrorIs503AndDeadlineIs504() throws Exception {
        String id = createSession("alice");
        f.agent =
                r ->
                        new AgentResponse(
                                "provider failed",
                                1,
                                List.of(),
                                "t",
                                AgentResponse.StopReason.PROVIDER_ERROR);
        postJson("/api/v1/sessions/" + id + "/messages", "{\"message\":\"hi\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PROVIDER_UNAVAILABLE"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
        f.agent =
                r ->
                        new AgentResponse(
                                "too slow",
                                1,
                                List.of(),
                                "t",
                                AgentResponse.StopReason.DEADLINE_EXCEEDED);
        postJson("/api/v1/sessions/" + id + "/messages", "{\"message\":\"hi\"}")
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("DEADLINE_EXCEEDED"));
    }

    @Test
    void frameworkErrorsKeepTheirStatus() throws Exception {
        mvc.perform(
                        post("/api/v1/sessions")
                                .header("Authorization", WebFixture.AUTH)
                                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                .content("profile=default"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                                        "/api/v1/sessions/x")
                                .header("Authorization", WebFixture.AUTH))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void cliSessionsAreNotReachableOverRest() throws Exception {
        String cli =
                f.sessions
                        .create(
                                "default",
                                io.kuul.core.model.Channel.CLI,
                                io.kuul.core.model.UserId.of("alice"))
                        .sessionId();

        mvc.perform(get("/api/v1/sessions/" + cli).header("Authorization", WebFixture.AUTH))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/sessions/" + cli).header("Authorization", WebFixture.AUTH))
                .andExpect(status().isNotFound());
    }
}
