package com.akiip.ingestion.application.events;

import java.util.Map;
import java.util.UUID;

import static com.akiip.ingestion.application.events.EventPayloads.uuid;

/** The fields of a {@code document.chunked.v1} message that the embedding worker needs. */
public record ChunkedDocumentEvent(
        UUID tenantId,
        UUID documentId,
        UUID documentVersionId,
        UUID ingestionJobId) {

    public static ChunkedDocumentEvent from(Map<String, Object> json) {
        return new ChunkedDocumentEvent(
                uuid(json, "tenantId"),
                uuid(json, "documentId"),
                uuid(json, "documentVersionId"),
                uuid(json, "ingestionJobId"));
    }
}
