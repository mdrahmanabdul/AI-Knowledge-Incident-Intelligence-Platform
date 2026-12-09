package com.akiip.query.application.search;

import com.akiip.query.domain.search.FusedHit;

/**
 * One returned result.
 *
 * @param rank        1 = best, in the returned order (after reranking, if it ran)
 * @param hit         the chunk and its keyword / vector / fused ranks
 * @param rerankScore 0..1 from the reranker; null if reranking did not run
 */
public record SearchResultItem(int rank, FusedHit hit, Double rerankScore) {
}
