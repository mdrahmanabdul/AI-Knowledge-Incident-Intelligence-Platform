package com.akiip.query.domain.search;

import java.util.UUID;

/**
 * One chunk found by one retrieval method. Its rank is its position in that method's list.
 *
 * @param parentChunkId the bigger PARENT chunk around it (small-to-big: Day 13 gives the parent to the LLM)
 * @param content       the chunk text (redaction placeholders included)
 * @param score         method-specific: ts_rank for keyword search, cosine similarity (1 = same) for vectors.
 *                      Scores of different methods cannot be compared; that is why we fuse ranks.
 */
public record ChunkHit(UUID chunkId, UUID documentId, UUID parentChunkId, String title, String docType,
                       String sectionPath, String content, double score) {

    /** What the reranker reads: the same "section path + text" that was embedded. */
    public String textForRanking() {
        return sectionPath == null || sectionPath.isBlank() ? content : sectionPath + "\n\n" + content;
    }
}
