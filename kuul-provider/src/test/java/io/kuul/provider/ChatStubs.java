package io.kuul.provider;

/** OpenAI-compatible chat completion response bodies for WireMock stubs. */
final class ChatStubs {

    private ChatStubs() {}

    static String text(String content, String model) {
        return """
        {"id":"chatcmpl-1","object":"chat.completion","created":1764547200,"model":"%s",
         "choices":[{"index":0,"finish_reason":"stop","logprobs":null,
           "message":{"role":"assistant","content":"%s"}}],
         "usage":{"prompt_tokens":12,"completion_tokens":7,"total_tokens":19}}
        """
                .formatted(model, content);
    }

    static String textWithoutUsage(String content) {
        return """
        {"id":"chatcmpl-2","object":"chat.completion","created":1764547200,"model":"m",
         "choices":[{"index":0,"finish_reason":"stop","logprobs":null,
           "message":{"role":"assistant","content":"%s"}}]}
        """
                .formatted(content);
    }

    static String toolCalls() {
        return """
        {"id":"chatcmpl-3","object":"chat.completion","created":1764547200,"model":"m",
         "choices":[{"index":0,"finish_reason":"tool_calls","logprobs":null,
           "message":{"role":"assistant","content":null,"tool_calls":[
             {"id":"call_1","type":"function",
              "function":{"name":"http_get","arguments":"{\\"url\\":\\"https://api.weather.example/bj\\"}"}},
             {"id":"call_2","type":"function",
              "function":{"name":"write_file","arguments":"{not json"}}]}}],
         "usage":{"prompt_tokens":30,"completion_tokens":11,"total_tokens":41}}
        """;
    }
}
