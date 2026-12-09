package com.akiip.query.application.answer;

import java.util.Set;

/**
 * A question to answer from the knowledge base.
 *
 * @param question       the question (for a follow-up in a conversation: the standalone version, Day 15)
 * @param docTypes       only search these document types; null or empty = all
 * @param maxSources     most sources to give the LLM; null = akiip.answer.max-sources
 * @param allowTools     Day 25: the answer may use the user's tools (live data, or a proposed action to confirm)
 * @param conversationId the conversation the question belongs to, if any (recorded on tool actions)
 */
public record AnswerCommand(String question, Set<String> docTypes, Integer maxSources, boolean allowTools,
                            java.util.UUID conversationId) {

    public AnswerCommand(String question, Set<String> docTypes, Integer maxSources) {
        this(question, docTypes, maxSources, false, null);
    }

    public static AnswerCommand of(String question) {
        return new AnswerCommand(question, null, null);
    }
}
