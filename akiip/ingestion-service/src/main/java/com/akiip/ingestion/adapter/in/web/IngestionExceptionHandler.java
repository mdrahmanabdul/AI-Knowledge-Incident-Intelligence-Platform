package com.akiip.ingestion.adapter.in.web;

import com.akiip.ingestion.application.UploadRejectedException;
import com.akiip.ingestion.application.port.out.ObjectStorageException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static com.akiip.commons.web.ProblemDetailsExceptionHandler.problem;

/**
 * Turns ingestion errors into RFC 9457 problem+json (same format as platform-commons).
 * HIGHEST_PRECEDENCE: Spring asks this advice before the shared one, whose catch-all
 * {@code Exception} handler would otherwise answer 500 for everything below.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class IngestionExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(IngestionExceptionHandler.class);

    @ExceptionHandler(UploadRejectedException.class)
    ProblemDetail handleRejected(UploadRejectedException ex, HttpServletRequest request) {
        return switch (ex.reason()) {
            case EMPTY_FILE -> problem(HttpStatus.BAD_REQUEST, "empty-file", "Empty file", ex.getMessage(), request);
            case INVALID_NAME -> problem(HttpStatus.BAD_REQUEST, "invalid-file-name", "Invalid file name",
                    ex.getMessage(), request);
            case UNSUPPORTED_TYPE -> problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-file-type",
                    "Unsupported file type", ex.getMessage(), request);
            case UNKNOWN_TENANT -> problem(HttpStatus.FORBIDDEN, "unknown-tenant", "Unknown tenant",
                    ex.getMessage(), request);
            case INVALID_REQUEST -> problem(HttpStatus.BAD_REQUEST, "invalid-request", "Invalid request",
                    ex.getMessage(), request);
        };
    }

    @ExceptionHandler(ObjectStorageException.class)
    ProblemDetail handleStorage(ObjectStorageException ex, HttpServletRequest request) {
        log.error("Object storage failure on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "storage-unavailable", "Storage unavailable",
                "The document store is not available right now. Please try again in a moment.", request);
    }

    /** Two uploads of the same new file at the same instant: the database's unique key stops the second. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail handleConflict(DataIntegrityViolationException ex, HttpServletRequest request) {
        log.warn("Concurrent change rejected on {} {}: {}", request.getMethod(), request.getRequestURI(),
                ex.getMostSpecificCause().getMessage());
        return problem(HttpStatus.CONFLICT, "concurrent-upload", "Concurrent upload",
                "The same document was being changed by another request. Please retry.", request);
    }
}
