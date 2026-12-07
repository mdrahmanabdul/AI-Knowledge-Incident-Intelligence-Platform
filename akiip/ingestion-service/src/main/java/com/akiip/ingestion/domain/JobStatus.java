package com.akiip.ingestion.domain;

public enum JobStatus {
    QUEUED,
    RUNNING,
    PARTIAL,
    SUCCEEDED,
    FAILED,
    /** Stopped because its document was deleted while it was still running. */
    CANCELLED
}
