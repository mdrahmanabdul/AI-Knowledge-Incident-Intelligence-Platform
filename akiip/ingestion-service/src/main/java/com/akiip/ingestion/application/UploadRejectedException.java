package com.akiip.ingestion.application;

/**
 * The upload can't be accepted. {@link Reason} decides the HTTP status in the web adapter:
 * EMPTY_FILE / INVALID_NAME / INVALID_REQUEST -> 400, UNSUPPORTED_TYPE -> 415, UNKNOWN_TENANT -> 403.
 */
public class UploadRejectedException extends RuntimeException {

    public enum Reason { EMPTY_FILE, INVALID_NAME, UNSUPPORTED_TYPE, UNKNOWN_TENANT, INVALID_REQUEST }

    private final Reason reason;

    public UploadRejectedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
