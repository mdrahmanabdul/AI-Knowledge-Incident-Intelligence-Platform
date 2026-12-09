package com.akiip.query.application.answer;

import java.util.List;

/**
 * Progress callbacks while an answer is produced (Day 16 streaming). All methods have empty defaults:
 * the one-shot API passes {@link #NONE}; the SSE endpoint forwards each call to the browser.
 */
public interface AnswerListener {

    AnswerListener NONE = new AnswerListener() {
    };

    /** A step started: "rewriting", "retrieving", "using-tools", "generating", "verifying". */
    default void stage(String stage) {
    }

    /** The sources the LLM will read, before generation starts. */
    default void sources(List<NumberedSource> sources) {
    }

    /** Day 25: a tool action was run or proposed. */
    default void action(ActionView action) {
    }

    /** A piece of the answer text. */
    default void token(String text) {
    }

    /** True if this listener wants the answer token by token (then the LLM is called in streaming mode). */
    default boolean streaming() {
        return false;
    }
}
