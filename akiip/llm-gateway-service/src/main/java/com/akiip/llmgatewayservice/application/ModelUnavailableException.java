package com.akiip.llmgatewayservice.application;

/** Neither the route's model nor its fallback answered. HTTP 503. */
public class ModelUnavailableException extends RuntimeException {

    public ModelUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
