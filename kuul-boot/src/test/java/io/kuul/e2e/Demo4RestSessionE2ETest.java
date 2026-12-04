package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * Demo 4 (US-5): a REST session — create, two messages, read, survive a restart with its history,
 * then archive. Stored in SQLite.
 */
class Demo4RestSessionE2ETest {

    @RegisterExtension
    static WireMockExtension llm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @TempDir Path tmp;

    private RestFixture app;

    @AfterEach
    void stop() {
        if (app != null) {
            app.stop();
        }
    }

    @Test
    void sessionLifecycleOverRestSurvivesARestart() throws Exception {
        RestFixture.answerAlways(llm, "你好，我是 kuul。");
        app = new RestFixture(tmp, llm, "[]").start();

        JsonNode created =
                app.json(
                        "POST", "/sessions", "{\"profile\":\"default\",\"userId\":\"alice\"}", 201);
        String id = created.path("sessionId").asString();
        System.out.println("[Demo 4] created " + created);
        assertThat(created.path("status").asString()).isEqualTo("active");
        assertThat(created.path("userId").asString()).isEqualTo("alice");

        JsonNode first =
                app.json("POST", "/sessions/" + id + "/messages", "{\"message\":\"你好\"}", 200);
        app.json("POST", "/sessions/" + id + "/messages", "{\"message\":\"再说一次\"}", 200);
        System.out.println("[Demo 4] reply " + first);
        assertThat(first.path("stopReason").asString()).isEqualTo("FINAL_ANSWER");
        assertThat(first.path("traceId").asString()).isNotBlank();
        assertThat(app.json("GET", "/sessions/" + id, null, 200).path("messages").size())
                .isEqualTo(4);

        // restart: a new process on the same workspace keeps the session and its history
        app.stop();
        app.start();
        JsonNode after = app.json("GET", "/sessions/" + id, null, 200);
        System.out.println(
                "[Demo 4] after restart: " + after.path("messages").size() + " messages");
        assertThat(after.path("messages").size()).isEqualTo(4);
        assertThat(after.path("messages").get(0).path("content").asString()).isEqualTo("你好");
        app.json("POST", "/sessions/" + id + "/messages", "{\"message\":\"还记得吗\"}", 200);
        assertThat(app.json("GET", "/sessions/" + id, null, 200).path("messages").size())
                .isEqualTo(6);

        JsonNode archived = app.json("DELETE", "/sessions/" + id, null, 200);
        System.out.println("[Demo 4] deleted → " + archived);
        assertThat(archived.path("status").asString()).isEqualTo("archived");
        assertThat(app.json("DELETE", "/sessions/" + id, null, 200).path("status").asString())
                .isEqualTo("archived");
        JsonNode refused =
                app.json("POST", "/sessions/" + id + "/messages", "{\"message\":\"hi\"}", 404);
        assertThat(refused.path("code").asString()).isEqualTo("SESSION_ARCHIVED");
    }
}
