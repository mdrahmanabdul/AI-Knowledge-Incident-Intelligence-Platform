package com.akiip.toolexecutionservice.application;

/** The caller may not do this (tool not allowed, not the requester, not an approver, four-eyes rule). HTTP 403. */
public class ToolDeniedException extends RuntimeException {

    public ToolDeniedException(String message) {
        super(message);
    }
}
