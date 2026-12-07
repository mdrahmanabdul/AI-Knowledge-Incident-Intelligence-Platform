package com.akiip.ingestion.application.events;

/**
 * The message itself is broken (not JSON, required field missing). Retrying can't help,
 * so the Kafka error handler sends it straight to the dead-letter queue.
 */
public class MalformedEventException extends RuntimeException {

    public MalformedEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
