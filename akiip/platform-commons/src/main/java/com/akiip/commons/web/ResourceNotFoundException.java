package com.akiip.commons.web;

/** Throw from any service when a requested thing does not exist (or is not visible). Returned as 404. */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String resource, Object id) {
        super(resource + " '" + id + "' was not found.");
    }
}
