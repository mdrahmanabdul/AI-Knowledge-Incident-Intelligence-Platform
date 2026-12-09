package com.akiip.query.application.port.out;

import java.util.function.Consumer;

/**
 * PORT: what the core needs from "an LLM", with no Spring AI / Ollama / Bedrock types.
 * Adapters in adapter/out/llm implement it. Switching Ollama -> Bedrock = a new adapter, same port.
 *
 * <p>Day 13 added {@link #generate} (system prompt + conversation, with token usage) and
 * Day 16 {@link #stream} (the same, token by token). Day 20 routes both through llm-gateway-service.
 */
public interface LlmPort {

    /** Day 2 smoke test: one question, the model's own knowledge, no sources. */
    String ask(String question);

    /**
     * One complete answer.
     *
     * @throws LlmUnavailableException if the model cannot be reached or fails
     */
    LlmResult generate(LlmRequest request);

    /**
     * The same answer as {@link #generate}, but every piece of text is passed to {@code onToken} as soon
     * as the model produces it. Returns the whole text and the token usage at the end.
     *
     * @throws LlmUnavailableException if the model cannot be reached or fails
     */
    LlmResult stream(LlmRequest request, Consumer<String> onToken);
}
