package com.akiip.llmgatewayservice.application;

import java.util.List;

/**
 * A generation request (body of POST /internal/v1/generate).
 *
 * @param purpose     ANSWER, REWRITE, BRIEFING, POSTMORTEM, CONTEXT, ... picks the route (model, limits, cache)
 * @param system      system prompt (rules), may be null
 * @param messages    conversation, the last one normally from the USER
 * @param temperature null = the route's default
 * @param maxTokens   null = the route's limit; never more than the route's limit
 */
public record GenerateRequest(String purpose, String system, List<Message> messages, Double temperature,
                              Integer maxTokens) {

    public record Message(String role, String content) {
    }
}
