package com.akiip.incidentintelligenceservice.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
class IncidentExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(IncidentExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException ex, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", "Invalid request", ex.getMessage(), request);
    }

    /** Another AKIIP service (search, LLM gateway, ingestion) failed or is down. */
    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail dependency(IllegalStateException ex, HttpServletRequest request) {
        log.warn("Dependency failure on {} {}: {}", request.getMethod(), request.getRequestURI(), ex.toString());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "dependency-unavailable", "A dependency is unavailable",
                ex.getMessage(), request);
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail database(DataAccessException ex, HttpServletRequest request) {
        log.error("Database failure on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "database-unavailable", "Database unavailable",
                "The incident database is not reachable right now.", request);
    }
}
