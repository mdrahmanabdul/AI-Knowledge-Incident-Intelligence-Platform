package com.akiip.query.domain.search;

/**
 * A chunk after Reciprocal Rank Fusion, with where each method had ranked it.
 *
 * @param keywordRank      1 = best keyword match; null = keyword search did not find it
 * @param keywordScore     ts_rank of the keyword match (null if not found by keyword search)
 * @param vectorRank       1 = closest vector; null = not among the vector candidates
 * @param vectorSimilarity cosine similarity (null if not found by vector search)
 * @param rrfScore         sum of 1 / (k + rank) over the methods that found it
 * @param fusedRank        1 = best after fusion
 */
public record FusedHit(ChunkHit chunk, Integer keywordRank, Double keywordScore, Integer vectorRank,
                       Double vectorSimilarity, double rrfScore, int fusedRank) {
}
