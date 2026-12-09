package com.akiip.query.application.answer;

/** Why no answer was written. */
public enum AbstainReason {
    /** Search found nothing in the knowledge base (that the user may read). */
    NO_RESULTS,
    /** Search found chunks, but the best one is not relevant enough (rerank score below akiip.search.abstain-below). */
    LOW_RELEVANCE,
    /** The LLM read the sources and said they do not contain the answer. */
    NOT_IN_SOURCES,
    /** Day 19: the question was refused by the input guardrail (e.g. a prompt-injection attempt). */
    BLOCKED
}
