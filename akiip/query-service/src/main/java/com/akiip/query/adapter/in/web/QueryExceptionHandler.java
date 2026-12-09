package com.akiip.query.adapter.in.web;

import com.akiip.query.application.search.InvalidSearchRequestException;
import com.akiip.query.application.search.SearchUnavailableException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static com.akiip.commons.web.ProblemDetailsExceptionHandler.problem;

/**
 * Turns query-service errors into RFC 9457 problem+json (same format as platform-commons).
 * HIGHEST_PRECEDENCE: asked before the shared handler, whose catch-all would answer 500.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class QueryExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(QueryExceptionHandler.class);

    @ExceptionHandler(InvalidSearchRequestException.class)
    ProblemDetail handleInvalid(InvalidSearchRequestException ex, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-search", "Invalid search request", ex.getMessage(), request);
    }

    @ExceptionHandler(SearchUnavailableException.class)
    ProblemDetail handleUnavailable(SearchUnavailableException ex, HttpServletRequest request) {
        log.warn("Search unavailable on {} {}: {}", request.getMethod(), request.getRequestURI(), ex.toString());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "search-unavailable", "Search unavailable",
                ex.getMessage(), request);
    }

    /** Database down: a query fails (DataAccessException) or no transaction can start (TransactionException). */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ProblemDetail handleDatabase(RuntimeException ex, HttpServletRequest request) {
        log.error("Database failure on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "database-unavailable", "Database unavailable",
                "The knowledge base is not reachable right now. Please try again in a moment.", request);
    }
}
