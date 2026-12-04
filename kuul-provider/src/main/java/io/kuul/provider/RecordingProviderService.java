package io.kuul.provider;

import io.kuul.core.CallContext;
import io.kuul.core.audit.AuditEvent;
import io.kuul.core.audit.AuditSink;
import io.kuul.core.audit.LlmCall;
import io.kuul.core.audit.LlmCallRecorder;
import io.kuul.core.audit.Redaction;
import io.kuul.core.provider.ProviderException;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import io.kuul.core.provider.ProviderService;
import io.kuul.governance.audit.Redactor;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wraps a provider so that every {@code chat} produces exactly one {@link LlmCall} and one {@code
 * llm_call} audit event, on success and on failure (core-spi invariant 3).
 */
public final class RecordingProviderService implements ProviderService {

    private static final Logger LOG = LoggerFactory.getLogger(RecordingProviderService.class);

    private final String providerName;
    private final String model;
    private final ProviderService delegate;
    private final LlmCallRecorder recorder;
    private final AuditSink audit;
    private final Redaction redaction;

    /** Redacts error text with the standard {@link Redactor}. */
    public RecordingProviderService(
            String providerName,
            String model,
            ProviderService delegate,
            LlmCallRecorder recorder,
            AuditSink audit) {
        this(providerName, model, delegate, recorder, audit, new Redactor());
    }

    public RecordingProviderService(
            String providerName,
            String model,
            ProviderService delegate,
            LlmCallRecorder recorder,
            AuditSink audit,
            Redaction redaction) {
        this.providerName = providerName;
        this.model = model;
        this.delegate = delegate;
        this.recorder = recorder;
        this.audit = audit;
        this.redaction = redaction;
    }

    @Override
    public ProviderResponse chat(ProviderRequest request) {
        long start = System.nanoTime();
        ProviderResponse response;
        try {
            response = delegate.chat(request);
        } catch (ProviderException e) {
            record(
                    request.context(),
                    model,
                    ProviderResponse.Usage.UNKNOWN,
                    elapsedMs(start),
                    e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            ProviderException wrapped =
                    new ProviderException(providerName, String.valueOf(e.getMessage()), e);
            record(
                    request.context(),
                    model,
                    ProviderResponse.Usage.UNKNOWN,
                    elapsedMs(start),
                    wrapped.getMessage());
            throw wrapped;
        }
        long latency = elapsedMs(start);
        String answeredBy = response.model() == null ? model : response.model();
        record(request.context(), answeredBy, response.usage(), latency, null);
        return new ProviderResponse(
                response.content(), response.toolCalls(), response.usage(), answeredBy, latency);
    }

    private void record(
            CallContext ctx,
            String usedModel,
            ProviderResponse.Usage usage,
            long latencyMs,
            String error) {
        boolean ok = error == null;
        Instant now = Instant.now();
        // a broken recorder must not cost the audit event, and neither may hide the call result
        try {
            recorder.record(
                    new LlmCall(
                            UUID.randomUUID().toString(),
                            ctx.sessionId(),
                            ctx.traceId(),
                            ctx.profileName(),
                            providerName,
                            usedModel,
                            usage.promptTokens(),
                            usage.completionTokens(),
                            latencyMs,
                            ok ? LlmCall.Status.OK : LlmCall.Status.ERROR,
                            ok ? null : redaction.redact(error),
                            now));
        } catch (RuntimeException e) {
            LOG.error(
                    "could not record llm call to {}: {}",
                    providerName,
                    e.getClass().getSimpleName());
        }
        try {
            audit.write(
                    new AuditEvent(
                            ctx.traceId(),
                            now,
                            ctx.actor(),
                            ctx.userId(),
                            null,
                            ctx.profileName(),
                            AuditEvent.Action.LLM_CALL,
                            providerName,
                            "model="
                                    + usedModel
                                    + " prompt_tokens="
                                    + usage.promptTokens()
                                    + " completion_tokens="
                                    + usage.completionTokens()
                                    + " latency_ms="
                                    + latencyMs,
                            ok ? "ok" : "error"));
        } catch (RuntimeException e) {
            LOG.error(
                    "could not audit llm call to {}: {}",
                    providerName,
                    e.getClass().getSimpleName());
        }
        LOG.info(
                "llm call {} model {} → {} in {} ms",
                providerName,
                usedModel,
                ok ? "ok" : "error",
                latencyMs);
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
