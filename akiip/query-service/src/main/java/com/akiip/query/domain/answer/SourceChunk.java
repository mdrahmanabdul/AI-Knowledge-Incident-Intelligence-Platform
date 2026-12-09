package com.akiip.query.domain.answer;

import java.util.Set;
import java.util.UUID;

/**
 * A chunk with what is needed to show it as a source or a citation.
 *
 * @param chunkLevel     PARENT / CHILD / SUMMARY
 * @param versionNo      the document version the chunk belongs to
 * @param latest         false if a newer version of the document replaced this chunk
 * @param documentStatus ACTIVE / DELETED
 * @param uri            link to the original, when the source has one (uploads have none)
 * @param allowedGroups  Day 17: groups allowed to read the document; empty = everyone in the tenant
 */
public record SourceChunk(UUID id, UUID documentId, UUID parentChunkId, String chunkLevel, String title,
                          String docType, Integer versionNo, String sectionPath, String content, Integer pageNo,
                          boolean latest, String documentStatus, String uri, Set<String> allowedGroups) {

    public SourceChunk {
        allowedGroups = allowedGroups == null ? Set.of() : Set.copyOf(allowedGroups);
    }

    public boolean visibleTo(Set<String> userGroups) {
        return allowedGroups.isEmpty() || allowedGroups.stream().anyMatch(userGroups::contains);
    }
}
