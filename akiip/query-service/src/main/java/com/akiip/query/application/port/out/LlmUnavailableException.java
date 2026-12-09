package com.akiip.query.application.port.out;

/** The LLM could not be reached, timed out, refused (quota) or failed. Shown to the caller as 503. */
public class LlmUnavailableException extends RuntimeException {

    public LlmUnavailableException(String message) {
        super(message);
    }

    public LlmUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
