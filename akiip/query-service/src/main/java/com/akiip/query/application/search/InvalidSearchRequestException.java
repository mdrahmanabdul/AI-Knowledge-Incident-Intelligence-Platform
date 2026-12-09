package com.akiip.query.application.search;

/** The search request is not valid (empty query, unknown document type ...): HTTP 400. */
public class InvalidSearchRequestException extends RuntimeException {

    public InvalidSearchRequestException(String message) {
        super(message);
    }
}
