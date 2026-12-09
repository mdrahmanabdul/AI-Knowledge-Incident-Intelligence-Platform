package com.akiip.query.application.port.out;

import java.util.List;

/**
 * PORT: a cross-encoder reranker (Day 12). Unlike embeddings, which compare two separately computed
 * vectors, a cross-encoder reads the question and one chunk TOGETHER and outputs how well the chunk
 * answers it. Much more accurate, much slower: so we only rerank the ~50 fused candidates.
 */
public interface RerankPort {

    /** False when switched off in configuration (akiip.rerank.enabled=false). */
    boolean enabled();

    /**
     * Relevance of each text to the query, between 0 (unrelated) and 1 (answers it).
     *
     * @return one score per text, in the same order as {@code texts}
     * @throws RerankUnavailableException if the reranker is off, unreachable, too slow or broken;
     *                                    callers then keep the fused order
     */
    List<Double> score(String query, List<String> texts);
}
