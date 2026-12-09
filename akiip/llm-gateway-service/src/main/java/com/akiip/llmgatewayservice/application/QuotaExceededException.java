package com.akiip.llmgatewayservice.application;

import java.time.Duration;

/** The tenant or user used its daily token budget. HTTP 429 with Retry-After. */
public class QuotaExceededException extends RuntimeException {

    private final Duration retryAfter;

    public QuotaExceededException(String message, Duration retryAfter) {
        super(message);
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
