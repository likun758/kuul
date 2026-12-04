package io.kuul.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.kuul.storage.KuulDatabase;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * Demo 5 (US-5): the query endpoints, authentication and governance. A bad key gets 401; a tool the
 * profile does not grant is denied; both show up in the audit JSONL and in SQLite under the
 * request's trace id; neither the API key nor the provider key appears anywhere (SC-006).
 */
class Demo5GovernanceE2ETest {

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
    void endpointsAuthAndGovernanceLeaveAFullTrail() throws Exception {
        // the model tries write_file, which the profile does not grant, then answers
        llm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .inScenario("d5")
                        .whenScenarioStateIs(STARTED)
                        .willSetStateTo("tried")
                        .willReturn(
                                okJson(
                                        RestFixture.toolCall(
                                                "call_1",
                                                "write_file",
                                                "{\"path\":\"workspace/x.md\",\"content\":\"x\"}"))));
        llm.stubFor(
                post(urlEqualTo("/llm/chat/completions"))
                        .inScenario("d5")
                        .whenScenarioStateIs("tried")
                        .willSetStateTo("done")
                        .willReturn(okJson(RestFixture.answer("I may not write files."))));
        app = new RestFixture(tmp, llm, "[http_get, save_memory, recall_memory]").start();

        JsonNode info = app.json("GET", "/info", null, 200);
        JsonNode profiles = app.json("GET", "/profiles", null, 200);
        JsonNode tools = app.json("GET", "/tools?profile=default", null, 200);
        JsonNode memory = app.json("GET", "/memory?profile=default&userId=alice", null, 200);
        System.out.println("[Demo 5] info " + info);
        System.out.println("[Demo 5] profiles " + profiles);
        System.out.println("[Demo 5] tools " + tools);
        assertThat(info.path("profilesLoaded").asInt()).isEqualTo(1);
        assertThat(profiles.get(0).path("name").asString()).isEqualTo("default");
        assertThat(tools.findValuesAsString("name"))
                .containsExactlyInAnyOrder("http_get", "save_memory", "recall_memory");
        assertThat(memory.path("content").asString()).isEmpty();

        HttpResponse<String> bad = app.call("GET", "/info", null, "wrong-key");
        HttpResponse<String> health = app.call("GET", "/health", null, null);
        System.out.println(
                "[Demo 5] bad key → " + bad.statusCode() + ", health → " + health.statusCode());
        assertThat(bad.statusCode()).isEqualTo(401);
        assertThat(health.statusCode()).isEqualTo(200);

        HttpResponse<String> invoke =
                app.call(
                        "POST",
                        "/agents/default/invoke",
                        "{\"message\":\"写个文件\",\"userId\":\"alice\"}",
                        RestFixture.API_KEY);
        String trace = invoke.headers().firstValue("X-Trace-Id").orElseThrow();
        JsonNode answer = RestFixture.JSON.readTree(invoke.body());
        System.out.println("[Demo 5] invoke → " + answer);
        assertThat(invoke.statusCode()).isEqualTo(200);
        assertThat(answer.path("traceId").asString()).isEqualTo(trace);
        assertThat(answer.path("toolCalls").get(0).path("status").asString()).isEqualTo("denied");

        // SQLite: the denied call and the model calls, under the request's trace id
        KuulDatabase db = app.ctx.getBean(KuulDatabase.class);
        List<Map<String, Object>> invocations =
                db.jdbc()
                        .sql("select tool_name, status from tool_invocations where trace_id = ?")
                        .param(trace)
                        .query()
                        .listOfRows();
        assertThat(invocations)
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.get("tool_name")).isEqualTo("write_file");
                    assertThat(r.get("status")).isEqualTo("denied");
                });
        assertThat(
                        db.jdbc()
                                .sql("select count(*) from llm_calls where trace_id = ?")
                                .param(trace)
                                .query(Integer.class)
                                .single())
                .isEqualTo(2);
        app.stop();

        // audit JSONL: unauthorized, policy_denied, api_access with the same trace
        List<JsonNode> audit = new ArrayList<>();
        try (Stream<Path> files = Files.list(app.workspace.resolve("logs/audit"))) {
            for (Path f : files.toList()) {
                for (String line : Files.readAllLines(f)) {
                    audit.add(RestFixture.JSON.readTree(line));
                }
            }
        }
        System.out.println(
                "[Demo 5] audit actions: "
                        + audit.stream()
                                .map(a ->
                                        a.path("action").asString()
                                                + "/"
                                                + a.path("outcome").asString())
                                .toList());
        assertThat(audit)
                .anySatisfy(a -> {
                    assertThat(a.path("action").asString()).isEqualTo("api_access");
                    assertThat(a.path("outcome").asString()).isEqualTo("unauthorized");
                });
        assertThat(audit)
                .anySatisfy(a -> {
                    assertThat(a.path("action").asString()).isEqualTo("policy_denied");
                    assertThat(a.path("trace_id").asString()).isEqualTo(trace);
                    assertThat(a.path("target").asString()).isEqualTo("write_file");
                });
        assertThat(audit)
                .filteredOn(a -> a.path("trace_id").asString().equals(trace))
                .extracting(a -> a.path("action").asString())
                .contains("llm_call", "policy_denied", "api_access");
        assertThat(audit)
                .noneMatch(a ->
                        a.path("action").asString().equals("api_access")
                                && a.path("target").asString().endsWith("/health"));

        // SC-006: neither key appears in the audit log, the app log or the database file
        for (Path f : allFiles(app.workspace.resolve("logs"), app.workspace.resolve("data"))) {
            String text = new String(Files.readAllBytes(f), StandardCharsets.ISO_8859_1);
            assertThat(text)
                    .as(f.toString())
                    .doesNotContain(RestFixture.API_KEY)
                    .doesNotContain(RestFixture.PROVIDER_KEY);
        }
    }

    private static List<Path> allFiles(Path... dirs) throws Exception {
        List<Path> out = new ArrayList<>();
        for (Path d : dirs) {
            try (Stream<Path> s = Files.walk(d)) {
                out.addAll(s.filter(Files::isRegularFile).toList());
            }
        }
        assertThat(out).isNotEmpty();
        return out;
    }
}
