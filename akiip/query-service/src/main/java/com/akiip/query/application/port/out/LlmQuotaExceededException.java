package com.akiip.query.application.port.out;

/** The LLM gateway refused the call: the user's or tenant's daily token budget is used up (Day 20). HTTP 429. */
public class LlmQuotaExceededException extends LlmUnavailableException {

    public LlmQuotaExceededException(String message) {
        super(message);
    }
}
