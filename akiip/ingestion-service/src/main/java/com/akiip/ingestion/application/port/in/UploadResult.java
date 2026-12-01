package com.akiip.ingestion.application.port.in;

import java.util.UUID;

/**
 * Outcome of an upload.
 *
 * @param duplicate      true = this exact content was already ingested; nothing new was stored or queued,
 *                       and the ids point at the existing document/version
 * @param ingestionJobId the job that processes (or processed) this version; can be null only for
 *                       versions created before Day 5
 */
public record UploadResult(
        UUID documentId,
        UUID documentVersionId,
        int versionNo,
        UUID ingestionJobId,
        String contentHash,
        boolean duplicate) {
}
