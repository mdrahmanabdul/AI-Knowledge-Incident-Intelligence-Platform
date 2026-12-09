package com.akiip.query.application.port.out;

/** The reranker could not score the candidates; the message says why (shown to the caller). */
public class RerankUnavailableException extends RuntimeException {

    public RerankUnavailableException(String message) {
        super(message);
    }

    public RerankUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
