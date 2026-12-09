package com.akiip.query.application.answer;

/**
 * How much to trust an answer (Day 14). Derived from two independent signals:
 * <ul>
 *   <li>relevance: how well the best source matches the question (reranker score)</li>
 *   <li>groundedness: how many of the answer's statements are supported by the sources they cite</li>
 * </ul>
 * NONE is used when the system abstained (no answer was written).
 */
public enum Confidence {
    HIGH, MEDIUM, LOW, NONE;

    static Confidence of(double groundedness, boolean reranked, Double topScore, AnswerProperties properties) {
        double relevance = topScore == null ? 0 : topScore;
        if (groundedness >= properties.highConfidence() && reranked && relevance >= properties.highRelevance()) {
            return HIGH;
        }
        if (groundedness >= properties.mediumConfidence()) {
            return MEDIUM;
        }
        return LOW;
    }
}
