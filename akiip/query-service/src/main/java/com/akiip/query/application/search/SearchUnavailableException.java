package com.akiip.query.application.search;

/** A required part of search is down (e.g. the embedding model for a VECTOR search): HTTP 503. */
public class SearchUnavailableException extends RuntimeException {

    public SearchUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
