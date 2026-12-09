package com.akiip.query.domain.search;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reciprocal Rank Fusion (Cormack, Clarke and Buettcher, 2009): merges ranked lists using only the
 * ranks, because a ts_rank of 0.12 and a cosine similarity of 0.71 are on different scales.
 *
 * <pre>
 *   rrfScore(chunk) = sum over the lists that contain it of  1 / (k + rank)      (rank starts at 1)
 * </pre>
 * With k = 60: rank 1 is worth 1/61 = 0.0164, rank 10 is worth 1/70 = 0.0143. A chunk that both
 * methods found (keyword rank 3, vector rank 5: 0.0159 + 0.0154 = 0.0313) beats a chunk that only one
 * method ranked first (0.0164). A larger k flattens the differences between ranks.
 *
 * <p>Ties (same score) are broken by the better single rank, then by chunk id, so the order is
 * always the same for the same input.
 */
public final class ReciprocalRankFusion {

    public static final int DEFAULT_K = 60;

    private ReciprocalRankFusion() {
    }

    /**
     * @param keyword keyword-search results, best first (may be empty)
     * @param vector  vector-search results, best first (may be empty)
     * @param k       the RRF constant (60)
     * @param limit   how many fused results to keep
     */
    public static List<FusedHit> fuse(List<ChunkHit> keyword, List<ChunkHit> vector, int k, int limit) {
        if (k < 1) {
            throw new IllegalArgumentException("k must be at least 1, was " + k);
        }
        Map<UUID, Candidate> candidates = new LinkedHashMap<>();
        for (int i = 0; i < keyword.size(); i++) {
            ChunkHit hit = keyword.get(i);
            Candidate candidate = candidates.computeIfAbsent(hit.chunkId(), id -> new Candidate(hit));
            if (candidate.keywordRank == null) {          // a chunk listed twice keeps its better rank
                candidate.keywordRank = i + 1;
                candidate.keywordScore = hit.score();
            }
        }
        for (int i = 0; i < vector.size(); i++) {
            ChunkHit hit = vector.get(i);
            Candidate candidate = candidates.computeIfAbsent(hit.chunkId(), id -> new Candidate(hit));
            if (candidate.vectorRank == null) {
                candidate.vectorRank = i + 1;
                candidate.vectorSimilarity = hit.score();
            }
        }

        List<Candidate> sorted = new ArrayList<>(candidates.values());
        for (Candidate candidate : sorted) {
            candidate.rrfScore = contribution(candidate.keywordRank, k) + contribution(candidate.vectorRank, k);
        }
        sorted.sort(Comparator.comparingDouble((Candidate c) -> c.rrfScore).reversed()
                .thenComparingInt(Candidate::bestRank)
                .thenComparing(c -> c.chunk.chunkId()));

        List<FusedHit> fused = new ArrayList<>(Math.min(limit, sorted.size()));
        for (int i = 0; i < sorted.size() && i < limit; i++) {
            Candidate c = sorted.get(i);
            fused.add(new FusedHit(c.chunk, c.keywordRank, c.keywordScore, c.vectorRank, c.vectorSimilarity,
                    c.rrfScore, i + 1));
        }
        return fused;
    }

    private static double contribution(Integer rank, int k) {
        return rank == null ? 0.0 : 1.0 / (k + rank);
    }

    private static final class Candidate {
        final ChunkHit chunk;
        Integer keywordRank;
        Double keywordScore;
        Integer vectorRank;
        Double vectorSimilarity;
        double rrfScore;

        Candidate(ChunkHit chunk) {
            this.chunk = chunk;
        }

        int bestRank() {
            return Math.min(keywordRank == null ? Integer.MAX_VALUE : keywordRank,
                    vectorRank == null ? Integer.MAX_VALUE : vectorRank);
        }
    }
}
