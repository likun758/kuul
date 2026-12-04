package io.kuul.channel;

import static org.assertj.core.api.Assertions.assertThat;

import io.kuul.core.agent.AgentException;
import io.kuul.core.agent.AgentService;
import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Channel;
import io.kuul.core.model.UserId;
import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CliChannelTest {

    private final List<AgentRequest> requests = new ArrayList<>();
    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    private final AgentService echo =
            request -> {
                requests.add(request);
                return new AgentResponse(
                        "echo: " + request.message(),
                        1,
                        List.of(),
                        "trace-1",
                        AgentResponse.StopReason.FINAL_ANSWER);
            };

    private CliChannel channel(AgentService agent, String input) {
        return new CliChannel(
                agent,
                "default",
                UserId.of("alice"),
                new BufferedReader(new StringReader(input)),
                new PrintWriter(out, true),
                new PrintWriter(err, true));
    }

    @Test
    void singleMessagePrintsOnlyTheReply() {
        int code = channel(echo, "").runOnce("hello");

        assertThat(code).isZero();
        assertThat(out.toString()).isEqualTo("echo: hello" + System.lineSeparator());
        AgentRequest r = requests.get(0);
        assertThat(r.channel()).isEqualTo(Channel.CLI);
        assertThat(r.profile()).isEqualTo("default");
        assertThat(r.userId()).isEqualTo(UserId.of("alice"));
        assertThat(r.actor()).isEqualTo("alice");
        assertThat(r.sessionId()).isNull();
    }

    @Test
    void interactiveLoopRunsUntilQuit() {
        int code = channel(echo, "one\n\n  \ntwo\n/quit\nnever\n").interactive();

        assertThat(code).isZero();
        assertThat(requests).extracting(AgentRequest::message).containsExactly("one", "two");
        assertThat(out.toString()).contains("echo: one").contains("echo: two");
    }

    @Test
    void interactiveLoopEndsAtEndOfInput() {
        assertThat(channel(echo, "one\n").interactive()).isZero();
        assertThat(requests).hasSize(1);
    }

    @Test
    void agentErrorsGoToStderrAndTheLoopContinues() {
        AgentService busy =
                request -> {
                    if (request.message().equals("bad")) {
                        throw new AgentException(AgentException.Code.SESSION_BUSY, "busy");
                    }
                    return echo.process(request);
                };

        CliChannel c = channel(busy, "bad\ngood\n/quit\n");

        assertThat(c.interactive()).isZero();
        assertThat(err.toString()).contains("kuul: busy");
        assertThat(out.toString()).contains("echo: good");
    }

    @Test
    void singleMessageFailureExitsWithOne() {
        AgentService failing =
                request -> {
                    throw new AgentException(AgentException.Code.PROFILE_NOT_FOUND, "no profile");
                };

        assertThat(channel(failing, "").runOnce("hi")).isEqualTo(1);
        assertThat(err.toString()).contains("kuul: no profile");
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void providerFailureIsAFailedRun() {
        AgentService down =
                request ->
                        new AgentResponse(
                                "The model provider 'deepseek' failed (trace t).",
                                1,
                                List.of(),
                                "t",
                                AgentResponse.StopReason.PROVIDER_ERROR);

        assertThat(channel(down, "").runOnce("hi")).isEqualTo(1);
        assertThat(err.toString()).contains("deepseek");
    }

    @Test
    void anUnexpectedErrorDoesNotEndTheChat() {
        AgentService flaky =
                request -> {
                    if (request.message().equals("boom")) {
                        throw new IllegalStateException("store down");
                    }
                    return echo.process(request);
                };

        assertThat(channel(flaky, "boom\nok\n/quit\n").interactive()).isZero();
        assertThat(err.toString()).contains("unexpected error");
        assertThat(out.toString()).contains("echo: ok");
    }
}
