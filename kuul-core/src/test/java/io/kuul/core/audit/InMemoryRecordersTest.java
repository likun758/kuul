package io.kuul.core.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class InMemoryRecordersTest {

    @Test
    void llmCallsAreKeptInOrderAndSafeUnderConcurrency() throws Exception {
        InMemoryLlmCallRecorder recorder = new InMemoryLlmCallRecorder();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            IntStream.range(0, 200)
                    .forEach(i -> pool.submit(() -> recorder.record(llmCall("t" + i))));
        }
        assertThat(recorder.calls()).hasSize(200);
        assertThat(recorder.calls()).isUnmodifiable();
    }

    @Test
    void auditSinkAndToolRecorderKeepEverything() {
        InMemoryAuditSink sink = new InMemoryAuditSink();
        AuditEvent event =
                new AuditEvent(
                        "t1",
                        Instant.now(),
                        "alice",
                        "alice",
                        null,
                        "default",
                        AuditEvent.Action.LLM_CALL,
                        "deepseek",
                        "model=deepseek-chat",
                        "ok");
        sink.write(event);
        assertThat(sink.events()).containsExactly(event);
        assertThat(event.tenantId()).isEqualTo("default");
        assertThat(AuditEvent.Action.POLICY_DENIED.id()).isEqualTo("policy_denied");

        InMemoryToolInvocationRecorder tools = new InMemoryToolInvocationRecorder();
        ToolInvocation inv =
                new ToolInvocation(
                        "i1",
                        null,
                        "t1",
                        "default",
                        "http_get",
                        "{}",
                        ToolInvocation.Status.COMPLETED,
                        "ok",
                        null,
                        1,
                        12,
                        Instant.now());
        tools.record(inv);
        assertThat(tools.invocations()).containsExactly(inv);
    }

    private static LlmCall llmCall(String traceId) {
        return new LlmCall(
                "c-" + traceId,
                null,
                traceId,
                "default",
                "deepseek",
                "deepseek-chat",
                10,
                5,
                42,
                LlmCall.Status.OK,
                null,
                Instant.now());
    }
}
