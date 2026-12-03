package io.kuul.core;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * Trace id of the current request, kept in the SLF4J MDC under {@value #MDC_KEY} so every log line,
 * audit event and call record of one request can be joined.
 */
public final class TraceContext {

    public static final String MDC_KEY = "trace_id";

    private TraceContext() {}

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static Optional<String> current() {
        return Optional.ofNullable(MDC.get(MDC_KEY));
    }

    /** Puts {@code traceId} into the MDC; closing the scope restores the previous value. */
    public static Scope open(String traceId) {
        String previous = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, traceId);
        return new Scope(traceId, previous);
    }

    /** An open trace scope. */
    public static final class Scope implements AutoCloseable {
        private final String traceId;
        private final String previous;

        private Scope(String traceId, String previous) {
            this.traceId = traceId;
            this.previous = previous;
        }

        public String traceId() {
            return traceId;
        }

        @Override
        public void close() {
            if (previous == null) {
                MDC.remove(MDC_KEY);
            } else {
                MDC.put(MDC_KEY, previous);
            }
        }
    }
}
