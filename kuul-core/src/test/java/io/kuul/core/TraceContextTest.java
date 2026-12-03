package io.kuul.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TraceContextTest {

    @Test
    void scopePutsAndClearsTheMdcKey() {
        String id = TraceContext.newTraceId();
        assertThat(id).hasSize(32).matches("[0-9a-f]+");
        try (TraceContext.Scope scope = TraceContext.open(id)) {
            assertThat(MDC.get(TraceContext.MDC_KEY)).isEqualTo(id);
            assertThat(TraceContext.current()).contains(id);
            assertThat(scope.traceId()).isEqualTo(id);
        }
        assertThat(MDC.get(TraceContext.MDC_KEY)).isNull();
        assertThat(TraceContext.current()).isEmpty();
    }

    @Test
    void nestedScopeRestoresTheOuterId() {
        try (TraceContext.Scope outer = TraceContext.open("outer")) {
            try (TraceContext.Scope inner = TraceContext.open("inner")) {
                assertThat(MDC.get(TraceContext.MDC_KEY)).isEqualTo("inner");
            }
            assertThat(MDC.get(TraceContext.MDC_KEY)).isEqualTo("outer");
        }
    }
}
