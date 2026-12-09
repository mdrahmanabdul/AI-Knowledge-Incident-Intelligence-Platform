package com.akiip.query.application.conversation;

import com.akiip.query.application.answer.Citation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A message as stored in the message table (Day 15). Fields after {@code content} are only set on ASSISTANT
 * messages.
 */
public record StoredMessage(UUID id, UUID conversationId, Role role, String content, String standaloneQuestion,
                            UUID retrievalLogId, boolean abstained, String abstainReason, String confidence,
                            Double groundedness, List<Citation> citations, List<String> warnings, String model,
                            Integer promptTokens, Integer completionTokens, Integer latencyMs, Instant createdAt) {

    public enum Role { USER, ASSISTANT }

    public StoredMessage {
        citations = citations == null ? List.of() : List.copyOf(citations);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public static StoredMessage user(UUID id, UUID conversationId, String content) {
        return new StoredMessage(id, conversationId, Role.USER, content, null, null, false, null, null, null,
                List.of(), List.of(), null, null, null, null, Instant.now());
    }
}
