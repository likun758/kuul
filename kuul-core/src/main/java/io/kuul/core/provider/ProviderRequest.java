package io.kuul.core.provider;

import io.kuul.core.CallContext;
import io.kuul.core.model.Message;
import io.kuul.core.model.ToolSpec;
import java.util.List;
import java.util.Objects;

/**
 * One model request.
 *
 * @param providerName name of the provider in kuul.yaml
 * @param messages conversation to send
 * @param tools tool definitions the model may call (definitions only)
 * @param temperature sampling temperature, or {@code null} for the provider default
 * @param context trace / session / profile / actor for records and audit
 */
public record ProviderRequest(
        String providerName,
        List<Message> messages,
        List<ToolSpec> tools,
        Double temperature,
        CallContext context) {

    public ProviderRequest {
        Objects.requireNonNull(providerName, "providerName");
        Objects.requireNonNull(context, "context");
        messages = List.copyOf(Objects.requireNonNull(messages, "messages"));
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}
