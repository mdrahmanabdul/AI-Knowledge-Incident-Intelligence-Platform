package com.akiip.query.application.port.out;

/**
 * What the LLM answered.
 *
 * @param text             the answer, with any private "thinking" removed
 * @param model            the model that answered (e.g. qwen3:4b), null if unknown
 * @param promptTokens     tokens read (null if the provider does not say)
 * @param completionTokens tokens written (null if the provider does not say)
 * @param cached           true if the answer came from the LLM gateway's response cache (Day 20)
 */
public record LlmResult(String text, String model, Integer promptTokens, Integer completionTokens, boolean cached) {

    public LlmResult(String text, String model, Integer promptTokens, Integer completionTokens) {
        this(text, model, promptTokens, completionTokens, false);
    }
}
