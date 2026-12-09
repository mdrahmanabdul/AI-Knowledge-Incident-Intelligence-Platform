package com.akiip.toolexecutionservice.adapter.in.web;

import com.akiip.toolexecutionservice.application.ActionStateException;
import com.akiip.toolexecutionservice.application.ToolDeniedException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static com.akiip.commons.web.ProblemDetailsExceptionHandler.problem;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ToolExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException ex, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", "Invalid request", ex.getMessage(), request);
    }

    @ExceptionHandler(ToolDeniedException.class)
    ProblemDetail denied(ToolDeniedException ex, HttpServletRequest request) {
        return problem(HttpStatus.FORBIDDEN, "tool-denied", "Not allowed", ex.getMessage(), request);
    }

    @ExceptionHandler(ActionStateException.class)
    ProblemDetail state(ActionStateException ex, HttpServletRequest request) {
        return problem(HttpStatus.CONFLICT, "invalid-action-state", "Action not in the right state", ex.getMessage(), request);
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail unavailable(IllegalStateException ex, HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "mcp-unavailable", "Tool server unavailable", ex.getMessage(), request);
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail database(DataAccessException ex, HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "database-unavailable", "Database unavailable",
                "The action store is not reachable right now.", request);
    }
}
