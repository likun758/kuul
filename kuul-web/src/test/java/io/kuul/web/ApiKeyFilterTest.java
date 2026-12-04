package io.kuul.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.kuul.core.audit.AuditEvent;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class ApiKeyFilterTest {

    private final WebFixture f = new WebFixture();
    private final MockMvc mvc = f.mvc();

    @Test
    void missingOrWrongKeyIs401AndAudited() throws Exception {
        mvc.perform(get("/api/v1/info"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(header().exists("X-Trace-Id"));
        mvc.perform(get("/api/v1/info").header("Authorization", "Bearer wrong"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/info").header("Authorization", WebFixture.KEY))
                .andExpect(status().isUnauthorized());

        assertThat(f.audit.events())
                .hasSize(3)
                .allSatisfy(e -> {
                    assertThat(e.action()).isEqualTo(AuditEvent.Action.API_ACCESS);
                    assertThat(e.outcome()).isEqualTo("unauthorized");
                    assertThat(e.actor()).isEqualTo("anonymous");
                    assertThat(e.summary()).contains("GET /api/v1/info").contains("401");
                });
    }

    @Test
    void authorizedRequestIsAuditedOnceWithItsStatus() throws Exception {
        mvc.perform(get("/api/v1/info").header("Authorization", WebFixture.AUTH))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/sessions/nope").header("Authorization", WebFixture.AUTH))
                .andExpect(status().isNotFound());

        assertThat(f.audit.events()).hasSize(2);
        AuditEvent ok = f.audit.events().get(0);
        assertThat(ok.outcome()).isEqualTo("ok");
        assertThat(ok.summary()).contains("200");
        assertThat(ok.actor())
                .isEqualTo(ApiKeys.keyId(WebFixture.KEY))
                .startsWith("key-")
                .hasSize(12);
        assertThat(ok.toString()).doesNotContain(WebFixture.KEY);
        AuditEvent err = f.audit.events().get(1);
        assertThat(err.outcome()).isEqualTo("error");
        assertThat(err.summary()).contains("404");
    }

    @Test
    void healthIsOpenAndNotAudited() throws Exception {
        mvc.perform(get("/api/v1/health")).andExpect(status().isOk());

        assertThat(f.audit.events()).isEmpty();
    }

    @Test
    void theTraceIdHeaderMatchesTheAuditEvent() throws Exception {
        String trace =
                mvc.perform(get("/api/v1/info").header("Authorization", WebFixture.AUTH))
                        .andReturn()
                        .getResponse()
                        .getHeader("X-Trace-Id");

        assertThat(f.audit.events().get(0).traceId()).isEqualTo(trace);
    }

    @Test
    void noConfiguredKeysMeansEverythingIsUnauthorized() {
        ApiKeys none = new ApiKeys("");

        assertThat(none.isEmpty()).isTrue();
        assertThat(none.match("anything")).isEmpty();
        assertThat(new ApiKeys(" a , b ").match("b")).contains(ApiKeys.keyId("b"));
    }
}
