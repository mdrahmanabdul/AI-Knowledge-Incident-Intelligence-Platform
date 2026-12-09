package com.akiip.toolexecutionservice.application;

/** The action is not in a state that allows this step (e.g. approving an expired action). HTTP 409. */
public class ActionStateException extends RuntimeException {

    public ActionStateException(String message) {
        super(message);
    }
}
