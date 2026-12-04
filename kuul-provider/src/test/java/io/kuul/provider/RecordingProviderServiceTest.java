package io.kuul.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.core.CallContext;
import io.kuul.core.audit.AuditEvent;
import io.kuul.core.audit.InMemoryAuditSink;
import io.kuul.core.audit.InMemoryLlmCallRecorder;
import io.kuul.core.audit.LlmCall;
import io.kuul.core.model.Message;
import io.kuul.core.provider.ProviderException;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import io.kuul.core.testing.ScriptedProvider;
import java.util.List;
import org.junit.jupiter.api.Test;

class RecordingProviderServiceTest {

    private final InMemoryLlmCallRecorder calls = new InMemoryLlmCallRecorder();
    private final InMemoryAuditSink audit = new InMemoryAuditSink();

    private static ProviderRequest request() {
        return new ProviderRequest(
                "deepseek",
                List.of(Message.user("hi")),
                List.of(),
                null,
                new CallContext("trace-9", "s-1", "default", "alice", "u-1"));
    }

    @Test
    void successWritesExactlyOneOkRecordAndOneAuditEvent() {
        ScriptedProvider delegate =
                new ScriptedProvider("deepseek")
                        .thenRespond(
                                new ProviderResponse(
                                        "hello",
                                        List.of(),
                                        new ProviderResponse.Usage(12, 7),
                                        "deepseek-chat",
                                        0));
        var recording =
                new RecordingProviderService("deepseek", "deepseek-chat", delegate, calls, audit);

        ProviderResponse response = recording.chat(request());

        assertThat(response.content()).isEqualTo("hello");
        assertThat(response.latencyMs()).isGreaterThanOrEqualTo(0);
        assertThat(calls.calls()).hasSize(1);
        LlmCall call = calls.calls().get(0);
        assertThat(call.status()).isEqualTo(LlmCall.Status.OK);
        assertThat(call.provider()).isEqualTo("deepseek");
        assertThat(call.model()).isEqualTo("deepseek-chat");
        assertThat(call.promptTokens()).isEqualTo(12);
        assertThat(call.completionTokens()).isEqualTo(7);
        assertThat(call.latencyMs()).isGreaterThanOrEqualTo(0);
        assertThat(call.traceId()).isEqualTo("trace-9");
        assertThat(call.sessionId()).isEqualTo("s-1");
        assertThat(call.profileName()).isEqualTo("default");
        assertThat(call.error()).isNull();

        assertThat(audit.events()).hasSize(1);
        AuditEvent event = audit.events().get(0);
        assertThat(event.action()).isEqualTo(AuditEvent.Action.LLM_CALL);
        assertThat(event.outcome()).isEqualTo("ok");
        assertThat(event.target()).isEqualTo("deepseek");
        assertThat(event.actor()).isEqualTo("alice");
        assertThat(event.userId()).isEqualTo("u-1");
        assertThat(event.traceId()).isEqualTo("trace-9");
    }

    @Test
    void failureWritesExactlyOneErrorRecordAndRethrows() {
        ScriptedProvider delegate = new ScriptedProvider("deepseek").thenFail("HTTP 503");
        var recording =
                new RecordingProviderService("deepseek", "deepseek-chat", delegate, calls, audit);

        assertThatThrownBy(() -> recording.chat(request())).isInstanceOf(ProviderException.class);

        assertThat(calls.calls()).hasSize(1);
        LlmCall call = calls.calls().get(0);
        assertThat(call.status()).isEqualTo(LlmCall.Status.ERROR);
        assertThat(call.error()).contains("HTTP 503");
        assertThat(call.promptTokens()).isNull();
        assertThat(audit.events())
                .singleElement()
                .satisfies(e -> assertThat(e.outcome()).isEqualTo("error"));
    }

    @Test
    void unexpectedExceptionIsStillRecordedAndWrapped() {
        var recording =
                new RecordingProviderService(
                        "deepseek",
                        "deepseek-chat",
                        req -> {
                            throw new IllegalStateException("boom");
                        },
                        calls,
                        audit);

        assertThatThrownBy(() -> recording.chat(request()))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("boom");
        assertThat(calls.calls())
                .singleElement()
                .satisfies(c -> assertThat(c.status()).isEqualTo(LlmCall.Status.ERROR));
    }

    @Test
    void secretsInProviderErrorTextAreRedactedBeforeRecording() {
        ScriptedProvider delegate =
                new ScriptedProvider("deepseek")
                        .thenFail("401: Authorization: Bearer sk-live-ABCDEFGHIJKLMNOP rejected");
        var recording =
                new RecordingProviderService("deepseek", "deepseek-chat", delegate, calls, audit);

        assertThatThrownBy(() -> recording.chat(request())).isInstanceOf(ProviderException.class);

        assertThat(calls.calls().get(0).error()).contains("401").doesNotContain("ABCDEFGHIJKLMNOP");
    }

    @Test
    void aFailingRecorderStillWritesTheAuditEvent() {
        ScriptedProvider delegate = new ScriptedProvider("deepseek").thenAnswer("hello");
        var recording =
                new RecordingProviderService(
                        "deepseek",
                        "deepseek-chat",
                        delegate,
                        call -> {
                            throw new IllegalStateException("db down");
                        },
                        audit);

        assertThat(recording.chat(request()).content()).isEqualTo("hello");
        assertThat(audit.events()).hasSize(1);
    }
}
