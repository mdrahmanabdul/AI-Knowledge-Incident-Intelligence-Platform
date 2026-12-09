package com.akiip.query.application.answer;

import java.util.UUID;

/**
 * One source as the LLM saw it: "[n]" in the answer refers to it.
 *
 * @param n              the number used in the prompt and in citations, from 1
 * @param chunkId        the chunk search found (CHILD or SUMMARY)
 * @param contextChunkId the chunk whose text was given to the LLM: the PARENT of chunkId (small-to-big), or chunkId
 * @param text           exactly what the LLM read for this source
 * @param snippet        the matched chunk's own text, shortened: what the UI shows under a citation
 * @param rerankScore    0..1 relevance from the reranker; null if it did not run
 * @param tokens         estimated tokens of {@code text}
 */
public record NumberedSource(int n, UUID chunkId, UUID contextChunkId, UUID documentId, String title, String docType,
                             String section, Integer versionNo, Integer pageNo, String uri, String text,
                             String snippet, Double rerankScore, int tokens) {
}
