package com.akiip.llmgatewayservice.adapter.in.web;

import com.akiip.llmgatewayservice.application.ModelUnavailableException;
import com.akiip.llmgatewayservice.application.QuotaExceededException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static com.akiip.commons.web.ProblemDetailsExceptionHandler.problem;

/** RFC 9457 problem+json for the gateway's own errors (asked before the shared handler). */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class GatewayExceptionHandler {

    @ExceptionHandler(QuotaExceededException.class)
    ProblemDetail quota(QuotaExceededException ex, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Retry-After", String.valueOf(Math.max(1, ex.retryAfter().toSeconds())));
        return problem(HttpStatus.TOO_MANY_REQUESTS, "quota-exceeded", "LLM quota exceeded", ex.getMessage(), request);
    }

    @ExceptionHandler(ModelUnavailableException.class)
    ProblemDetail model(ModelUnavailableException ex, HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "model-unavailable", "Model unavailable", ex.getMessage(), request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException ex, HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", "Invalid request", ex.getMessage(), request);
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail database(DataAccessException ex, HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "database-unavailable", "Database unavailable",
                "The usage log is not reachable, so quotas cannot be checked. Please try again.", request);
    }
}
