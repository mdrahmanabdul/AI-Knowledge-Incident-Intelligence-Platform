package com.akiip.ingestion.application.parsing;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The parsed JSON file in object storage ({@code tenants/{tenant}/parsed/{versionId}.json}).
 * Written by the parse worker (Day 6), read by the chunk worker (Day 7).
 * formatVersion lets later code read files written by older code.
 * redactions: how many personal values / secrets were replaced, per type (Day 9); never the values.
 */
public record ParsedDocumentFile(
        int formatVersion,
        UUID tenantId,
        UUID documentId,
        UUID documentVersionId,
        String title,
        String fileName,
        String mimeType,
        String parser,
        Integer pageCount,
        Instant parsedAt,
        List<ParsedSection> sections,
        Map<String, Integer> redactions) {

    public ParsedDocumentFile {
        sections = sections == null ? List.of() : List.copyOf(sections);
        redactions = redactions == null ? Map.of() : Map.copyOf(redactions);   // files from before Day 9 have none
    }
}
