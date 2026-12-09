package com.akiip.query.application.answer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * akiip.answer.* in application.properties (Days 13-14, explained there).
 *
 * @param maxSources          most sources given to the LLM (the top reranked chunks)
 * @param contextTokenBudget  most tokens of source text in one prompt (all sources together)
 * @param maxSourceTokens     a PARENT longer than this is not used; the matched CHILD is used instead
 * @param temperature         0 = the model sticks to the most likely words; keep it low for grounded answers
 * @param maxAnswerTokens     longest answer the model may write
 * @param minSupport          share (0..1) of a sentence's words that must appear in its cited sources
 *                            for the citation to count as verified (Day 14)
 * @param highConfidence      groundedness from which an answer can be HIGH confidence (Day 14)
 * @param mediumConfidence    groundedness from which an answer is at least MEDIUM confidence (Day 14)
 * @param highRelevance       best rerank score needed for HIGH confidence (Day 14)
 */
@ConfigurationProperties(prefix = "akiip.answer")
public record AnswerProperties(@DefaultValue("8") int maxSources,
                               @DefaultValue("3000") int contextTokenBudget,
                               @DefaultValue("1000") int maxSourceTokens,
                               @DefaultValue("0.1") double temperature,
                               @DefaultValue("700") int maxAnswerTokens,
                               @DefaultValue("0.45") double minSupport,
                               @DefaultValue("0.8") double highConfidence,
                               @DefaultValue("0.5") double mediumConfidence,
                               @DefaultValue("0.5") double highRelevance) {

    public AnswerProperties {
        if (maxSources < 1 || maxSources > 20) {
            throw new IllegalArgumentException("akiip.answer.max-sources must be 1..20");
        }
        if (contextTokenBudget < 200) {
            throw new IllegalArgumentException("akiip.answer.context-token-budget must be at least 200");
        }
        if (maxSourceTokens < 50 || maxSourceTokens > contextTokenBudget) {
            throw new IllegalArgumentException("akiip.answer.max-source-tokens must be 50..context-token-budget");
        }
        if (minSupport < 0 || minSupport > 1) {
            throw new IllegalArgumentException("akiip.answer.min-support must be between 0 and 1");
        }
    }

    /** Defaults, for tests and tools. */
    public static AnswerProperties defaults() {
        return new AnswerProperties(8, 3000, 1000, 0.1, 700, 0.45, 0.8, 0.5, 0.5);
    }
}
