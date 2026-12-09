package com.akiip.query.adapter.in.web;

import com.akiip.query.application.search.SearchOutcome;
import com.akiip.query.application.search.SearchResultItem;
import com.akiip.query.domain.search.FusedHit;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * JSON returned by POST /api/v1/search. Each result shows how every stage ranked it, so you can see
 * why it is where it is: keywordRank / vectorRank (null = that method did not find it), fusedRank
 * after RRF, rerankScore from the cross-encoder.
 */
public record SearchResponse(UUID retrievalLogId, String query, boolean queryRedacted, String mode, boolean reranked,
                      String rerankFallback, boolean abstained, Double topScore, int keywordHits, int vectorHits,
                      List<String> warnings, Map<String, Long> timingsMs, long latencyMs, List<Result> results) {

    private static final int SNIPPET_CHARS = 300;

    static SearchResponse from(SearchOutcome outcome) {
        return new SearchResponse(outcome.retrievalLogId(), outcome.query(), outcome.queryRedacted(),
                outcome.mode().name(), outcome.reranked(), outcome.rerankFallback(), outcome.abstained(),
                outcome.topScore(), outcome.keywordHits(), outcome.vectorHits(), outcome.warnings(),
                outcome.timingsMs(), outcome.latencyMs(),
                outcome.results().stream().map(Result::from).toList());
    }

    public record Result(int rank, UUID chunkId, UUID documentId, UUID parentChunkId, String title, String docType,
                  String sectionPath, String snippet, Integer keywordRank, Integer vectorRank, int fusedRank,
                  double rrfScore, Double rerankScore) {

        static Result from(SearchResultItem item) {
            FusedHit hit = item.hit();
            return new Result(item.rank(), hit.chunk().chunkId(), hit.chunk().documentId(),
                    hit.chunk().parentChunkId(), hit.chunk().title(), hit.chunk().docType(),
                    hit.chunk().sectionPath(), snippet(hit.chunk().content()), hit.keywordRank(), hit.vectorRank(),
                    hit.fusedRank(), round(hit.rrfScore()), item.rerankScore() == null ? null : round(item.rerankScore()));
        }

        private static String snippet(String content) {
            String flat = content.replaceAll("\\s+", " ").strip();
            return flat.length() <= SNIPPET_CHARS ? flat : flat.substring(0, SNIPPET_CHARS) + "...";
        }

        private static double round(double value) {
            return Math.round(value * 10_000d) / 10_000d;
        }
    }
}
