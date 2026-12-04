package io.kuul.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

class QueryControllersTest {

    private final WebFixture f = new WebFixture();
    private final MockMvc mvc = f.mvc();

    @Test
    void profiles() throws Exception {
        mvc.perform(get("/api/v1/profiles").header("Authorization", WebFixture.AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].name").value("default"))
                .andExpect(jsonPath("$[1].provider").value("deepseek"))
                .andExpect(jsonPath("$[1].description").value("the default agent"))
                .andExpect(jsonPath("$[1].tools[0]").value("http_get"));
    }

    @Test
    void toolsAllAndPerProfile() throws Exception {
        mvc.perform(get("/api/v1/tools").header("Authorization", WebFixture.AUTH))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].risk").value("HIGH"))
                .andExpect(jsonPath("$[1].source").value("builtin"));
        mvc.perform(get("/api/v1/tools?profile=default").header("Authorization", WebFixture.AUTH))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("http_get"));
        mvc.perform(get("/api/v1/tools?profile=nope").header("Authorization", WebFixture.AUTH))
                .andExpect(status().isNotFound());
    }

    @Test
    void memoryNeedsProfileAndUser() throws Exception {
        mvc.perform(
                        get("/api/v1/memory?profile=default&userId=alice")
                                .header("Authorization", WebFixture.AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("- likes English"))
                .andExpect(jsonPath("$.userId").value("alice"));
        // userId defaults to the caller's key id
        mvc.perform(get("/api/v1/memory?profile=default").header("Authorization", WebFixture.AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(ApiKeys.keyId(WebFixture.KEY)));
        mvc.perform(get("/api/v1/memory").header("Authorization", WebFixture.AUTH))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(
                        get("/api/v1/memory?profile=default&userId=..")
                                .header("Authorization", WebFixture.AUTH))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_USER_ID"));
    }

    @Test
    void infoAndHealth() throws Exception {
        mvc.perform(get("/api/v1/info").header("Authorization", WebFixture.AUTH))
                .andExpect(jsonPath("$.version").value("1.2.3"))
                .andExpect(jsonPath("$.profilesLoaded").value(2))
                .andExpect(jsonPath("$.mcpServers.github").value("CONNECTED"));
        mvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.checks.database").value("UP"))
                .andExpect(jsonPath("$.checks.providers.deepseek").value("UP"));
    }

    @Test
    void healthIs503WhenADependencyIsDown() throws Exception {
        WebFixture down = new WebFixture();
        down.databaseUp.set(false);

        down.mvc()
                .perform(get("/api/v1/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.checks.database").value("DOWN"));
    }
}
