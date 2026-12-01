package com.akiip.ingestion.application.port.out;

/** Object storage is down or refused the request. Returned to clients as 503 (try again later). */
public class ObjectStorageException extends RuntimeException {

    public ObjectStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
