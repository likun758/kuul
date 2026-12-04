package io.kuul.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Channel;
import io.kuul.core.model.Session;
import io.kuul.core.model.UserId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class AgentControllerTest {

    private final WebFixture f = new WebFixture();
    private final MockMvc mvc = f.mvc();

    @Test
    void invokeUsesAFreshSessionAndArchivesIt() throws Exception {
        List<String> used = new ArrayList<>();
        f.agent =
                r -> {
                    used.add(r.sessionId());
                    return new AgentResponse(
                            "done", 1, List.of(), "t", AgentResponse.StopReason.FINAL_ANSWER);
                };

        for (int i = 0; i < 2; i++) {
            mvc.perform(
                            post("/api/v1/agents/default/invoke")
                                    .header("Authorization", WebFixture.AUTH)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"message\":\"hi\",\"userId\":\"bob\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").value("done"));
        }

        assertThat(used).hasSize(2).doesNotHaveDuplicates();
        assertThat(used)
                .allSatisfy(id ->
                        assertThat(f.sessions.find(id).orElseThrow().status())
                                .isEqualTo(Session.Status.ARCHIVED));
        assertThat(f.sessions.findActive(Channel.REST, UserId.of("bob"), "default")).isEmpty();
    }

    @Test
    void sessionIsArchivedEvenWhenTheProviderFails() throws Exception {
        List<String> used = new ArrayList<>();
        f.agent =
                r -> {
                    used.add(r.sessionId());
                    return new AgentResponse(
                            "x", 1, List.of(), "t", AgentResponse.StopReason.PROVIDER_ERROR);
                };

        mvc.perform(
                        post("/api/v1/agents/default/invoke")
                                .header("Authorization", WebFixture.AUTH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"message\":\"hi\"}"))
                .andExpect(status().isServiceUnavailable());

        assertThat(f.sessions.find(used.get(0)).orElseThrow().status())
                .isEqualTo(Session.Status.ARCHIVED);
    }

    @Test
    void unknownAgentIs404() throws Exception {
        mvc.perform(
                        post("/api/v1/agents/nope/invoke")
                                .header("Authorization", WebFixture.AUTH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"message\":\"hi\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PROFILE_NOT_FOUND"));
    }
}
