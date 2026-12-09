package com.akiip.llmgatewayservice.application;

import java.util.List;
import java.util.function.Consumer;

/** PORT: one call to one model at the provider (Ollama today; Bedrock / vLLM are other adapters). */
public interface ModelClient {

    record ModelCall(String model, String system, List<GenerateRequest.Message> messages, double temperature,
                     int maxTokens) {
    }

    record ModelResponse(String text, String model, Integer promptTokens, Integer completionTokens) {
    }

    /** @throws RuntimeException when the provider is unreachable or fails */
    ModelResponse call(ModelCall call);

    /** Same as {@link #call}, passing text to {@code onToken} as it is produced. */
    ModelResponse stream(ModelCall call, Consumer<String> onToken);
}
