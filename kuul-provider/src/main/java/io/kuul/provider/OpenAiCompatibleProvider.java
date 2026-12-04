package io.kuul.provider;

import io.kuul.core.model.ToolCall;
import io.kuul.core.provider.ProviderException;
import io.kuul.core.provider.ProviderRequest;
import io.kuul.core.provider.ProviderResponse;
import io.kuul.core.provider.ProviderService;
import io.kuul.governance.config.KuulConfig;
import java.util.List;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;

/**
 * OpenAI-compatible provider (DeepSeek, Kimi, local servers). Uses Spring AI only as a protocol
 * adapter: calls {@code ChatModel.call(Prompt)} and nothing else (no fluent client, no advisors),
 * and hands the model {@link DefinitionOnlyToolCallback}s only (constitution IV). Tool calls come
 * back as data.
 */
public final class OpenAiCompatibleProvider implements ProviderService {

    private final KuulConfig.ProviderConfig config;
    private final OpenAiChatModel model;

    public OpenAiCompatibleProvider(KuulConfig.ProviderConfig config) {
        this.config = config;
        this.model =
                OpenAiChatModel.builder()
                        .options(
                                OpenAiChatOptions.builder()
                                        .baseUrl(config.baseUrl())
                                        // "" = no-auth mode; null would make Spring AI fall
                                        // back to OPENAI_API_KEY from the environment and send
                                        // it to this provider's base_url
                                        .apiKey(config.apiKey() == null ? "" : config.apiKey())
                                        .model(config.model())
                                        .timeout(config.timeout())
                                        // no hidden retries: each attempt must be one LlmCall
                                        // record
                                        .maxRetries(0)
                                        .build())
                        .build();
    }

    @Override
    public ProviderResponse chat(ProviderRequest request) {
        long start = System.nanoTime();
        ChatResponse response;
        try {
            response =
                    model.call(
                            new Prompt(
                                    SpringAiMessageMapper.toSpringAi(request.messages()),
                                    options(request)));
        } catch (RuntimeException e) {
            throw new ProviderException(config.name(), describe(e), e);
        }
        long latencyMs = (System.nanoTime() - start) / 1_000_000;
        Generation generation = response.getResult();
        if (generation == null) {
            throw new ProviderException(config.name(), "the model returned no choices");
        }
        AssistantMessage output = generation.getOutput();
        String answeredBy = response.getMetadata().getModel();
        List<ToolCall> toolCalls;
        try {
            toolCalls = SpringAiMessageMapper.toolCalls(output, decoder(request));
        } catch (RuntimeException e) {
            throw new ProviderException(config.name(), "malformed tool call: " + describe(e), e);
        }
        return new ProviderResponse(
                output.getText(),
                toolCalls,
                usage(response.getMetadata().getUsage()),
                answeredBy == null || answeredBy.isBlank() ? config.model() : answeredBy,
                latencyMs);
    }

    /** Every kuul tool name in the request (offered tools and earlier calls), by wire name. */
    private static java.util.Map<String, String> decoder(ProviderRequest request) {
        java.util.List<String> names = new java.util.ArrayList<>();
        request.tools().forEach(t -> names.add(t.name()));
        for (io.kuul.core.model.Message m : request.messages()) {
            m.toolCalls().forEach(c -> names.add(c.name()));
        }
        return ToolNames.decoder(names);
    }

    private OpenAiChatOptions options(ProviderRequest request) {
        List<ToolCallback> tools =
                request.tools().stream()
                        .<ToolCallback>map(DefinitionOnlyToolCallback::new)
                        .toList();
        OpenAiChatOptions.Builder builder = OpenAiChatOptions.builder().model(config.model());
        if (request.temperature() != null) {
            builder.temperature(request.temperature());
        }
        if (!tools.isEmpty()) {
            builder.toolCallbacks(tools);
        }
        return builder.build();
    }

    private static ProviderResponse.Usage usage(Usage usage) {
        if (usage == null || usage instanceof EmptyUsage) {
            return ProviderResponse.Usage.UNKNOWN;
        }
        return new ProviderResponse.Usage(usage.getPromptTokens(), usage.getCompletionTokens());
    }

    private static String describe(RuntimeException e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }
}
