package com.akiip.ingestion.application.chunking;

import com.akiip.ingestion.domain.ChunkLevel;

import java.util.List;
import java.util.Map;

/**
 * A chunk before it is saved. Ordinals count per level (PARENT 0,1,2... and CHILD 0,1,2...);
 * together with document + version they make the deterministic chunk id.
 *
 * @param parentOrdinal for a CHILD: ordinal of its PARENT; null for parents, summaries and OpenAPI operations
 * @param headingPath   where the text sits in the document, outermost heading first
 * @param metadata      error codes, HTTP statuses, exceptions, alert names; HTTP method/path for API chunks
 */
public record ChunkDraft(
        ChunkLevel level,
        int ordinal,
        Integer parentOrdinal,
        List<String> headingPath,
        Integer pageNo,
        String content,
        int tokenCount,
        Map<String, Object> metadata) {

    public ChunkDraft {
        headingPath = List.copyOf(headingPath);
        metadata = Map.copyOf(metadata);
    }

    /** "Runbook > Diagnosis > Step 2", or null for text before the first heading. */
    public String sectionPath() {
        return headingPath.isEmpty() ? null : String.join(" > ", headingPath);
    }
}
