package com.akiip.commons.web;

import com.akiip.commons.security.MissingTenantException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;
import java.time.Instant;

/**
 * One place that turns exceptions into RFC 9457 {@code application/problem+json} responses.
 *
 * <p>Extending {@link ResponseEntityExceptionHandler} already covers Spring MVC errors
 * (400 bad body, 404 no handler, 405 wrong method, 415, validation...) as ProblemDetail.
 * The methods below add our own exceptions and a safe catch-all that never leaks stack traces.
 */
@RestControllerAdvice
public class ProblemDetailsExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsExceptionHandler.class);

    @ExceptionHandler(MissingTenantException.class)
    ProblemDetail handleMissingTenant(MissingTenantException ex, HttpServletRequest request) {
        return problem(HttpStatus.FORBIDDEN, "missing-tenant", "Missing tenant", ex.getMessage(), request);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    ProblemDetail handleNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "not-found", "Not found", ex.getMessage(), request);
    }

    /** {@code @PreAuthorize} failures inside controllers. */
    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return problem(HttpStatus.FORBIDDEN, "forbidden", "Forbidden",
                "You are authenticated but not allowed to access this resource.", request);
    }

    /** Anything unexpected: log it with the stack trace, return a generic 500 without internals. */
    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpected(Exception ex, HttpServletRequest request) throws Exception {
        if (ex instanceof AuthenticationException) {
            throw ex; // let Spring Security's entry point answer with 401
        }
        log.error("Unhandled error on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Internal server error",
                "Something went wrong. Quote the timestamp when reporting this.", request);
    }

    public static ProblemDetail problem(HttpStatus status, String typeSlug, String title, String detail,
                                        HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(ProblemJson.TYPE_BASE + typeSlug));
        problem.setTitle(title);
        try {
            problem.setInstance(URI.create(request.getRequestURI()));
        } catch (IllegalArgumentException ignored) {
            // unusual characters in the path: leave instance empty
        }
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }
}
