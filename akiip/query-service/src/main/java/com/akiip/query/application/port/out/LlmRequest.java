package com.akiip.query.application.port.out;

import java.util.List;
import java.util.Objects;

/**
 * A request to the LLM.
 *
 * @param purpose     what the call is for: ANSWER, REWRITE, ... (Day 20: the LLM gateway picks the model
 *                    and the token budget per purpose; it is also written to the usage log)
 * @param system      the system prompt (rules), may be null
 * @param messages    the conversation; the last one is normally the USER message to answer
 * @param temperature 0 = most deterministic; null = the model's configured default
 * @param maxTokens   longest answer in tokens; null = no limit
 */
public record LlmRequest(String purpose, String system, List<LlmMessage> messages, Double temperature,
                         Integer maxTokens) {

    public LlmRequest {
        Objects.requireNonNull(purpose, "purpose");
        messages = List.copyOf(messages);
        if (messages.isEmpty()) {
            throw new IllegalArgumentException("An LLM request needs at least one message");
        }
    }

    public static LlmRequest of(String purpose, String system, String userMessage, Double temperature) {
        return new LlmRequest(purpose, system, List.of(LlmMessage.user(userMessage)), temperature, null);
    }
}
