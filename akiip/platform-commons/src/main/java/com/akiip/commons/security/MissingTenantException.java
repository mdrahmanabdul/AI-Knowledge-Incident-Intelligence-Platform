package com.akiip.commons.security;

/** The caller is authenticated but the token carries no usable tenant. Returned as 403. */
public class MissingTenantException extends RuntimeException {

    public MissingTenantException(String message) {
        super(message);
    }
}
