package com.akiip.ingestion.application.port.in;

import java.time.Instant;
import java.util.UUID;

/**
 * What GET /api/v1/ingestion-jobs/{id} returns. Document fields are null for jobs
 * that aren't about a single document (future connector syncs).
 */
public record IngestionJobView(
        UUID jobId,
        String type,
        String status,
        UUID documentId,
        String documentTitle,
        UUID documentVersionId,
        Integer versionNo,
        String versionStatus,
        int docsSeen,
        int docsChanged,
        int chunksIndexed,
        int errorCount,
        String errorSample,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt) {
}
