package com.akiip.ingestion.application.events;

import java.util.Map;
import java.util.UUID;

import static com.akiip.ingestion.application.events.EventPayloads.text;
import static com.akiip.ingestion.application.events.EventPayloads.uuid;

/** The fields of a {@code document.raw.v1} message that the parse worker needs. */
public record RawDocumentEvent(
        UUID tenantId,
        UUID documentId,
        UUID documentVersionId,
        UUID ingestionJobId,
        String title,
        String fileName,
        String mimeType,
        String rawObjectKey) {

    public static RawDocumentEvent from(Map<String, Object> json) {
        return new RawDocumentEvent(
                uuid(json, "tenantId"),
                uuid(json, "documentId"),
                uuid(json, "documentVersionId"),
                uuid(json, "ingestionJobId"),
                text(json, "title"),
                text(json, "fileName"),
                text(json, "mimeType"),
                text(json, "rawObjectKey"));
    }
}
