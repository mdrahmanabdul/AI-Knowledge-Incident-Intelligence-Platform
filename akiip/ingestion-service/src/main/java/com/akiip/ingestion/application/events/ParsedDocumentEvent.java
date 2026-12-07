package com.akiip.ingestion.application.events;

import java.util.Map;
import java.util.UUID;

import static com.akiip.ingestion.application.events.EventPayloads.text;
import static com.akiip.ingestion.application.events.EventPayloads.uuid;

/** The fields of a {@code document.parsed.v1} message that the chunk worker needs. */
public record ParsedDocumentEvent(
        UUID tenantId,
        UUID documentId,
        UUID documentVersionId,
        UUID ingestionJobId,
        String parsedObjectKey) {

    public static ParsedDocumentEvent from(Map<String, Object> json) {
        return new ParsedDocumentEvent(
                uuid(json, "tenantId"),
                uuid(json, "documentId"),
                uuid(json, "documentVersionId"),
                uuid(json, "ingestionJobId"),
                text(json, "parsedObjectKey"));
    }
}
