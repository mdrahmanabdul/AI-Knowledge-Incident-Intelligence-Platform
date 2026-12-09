package com.akiip.query.application.search;

import com.akiip.query.domain.search.SearchMode;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Everything a search produced; returned by the API and written to retrieval_log.
 *
 * @param retrievalLogId id of the retrieval_log row for this search
 * @param query          the query as it was searched: after PII redaction
 * @param queryRedacted  true if personal data or secrets were replaced in the query
 * @param keywordHits    candidates found by keyword search (0 if it did not run)
 * @param vectorHits     candidates found by vector search (0 if it did not run)
 * @param reranked       true if the reranker scored the candidates
 * @param rerankFallback why the reranker did not run (null if it ran or was not requested)
 * @param abstained      true if nothing was found, or the best rerank score is below
 *                       akiip.search.abstain-below: nothing is relevant enough to answer from
 * @param topScore       the best rerank score (null if not reranked)
 * @param warnings       degraded behaviour the caller should know about (e.g. vector search skipped)
 * @param timingsMs      milliseconds per step: embed, keyword, vector, rerank
 */
public record SearchOutcome(UUID retrievalLogId, String query, boolean queryRedacted, SearchMode mode,
                            List<SearchResultItem> results, int keywordHits, int vectorHits, boolean reranked,
                            String rerankFallback, boolean abstained, Double topScore, List<String> warnings,
                            Map<String, Long> timingsMs, long latencyMs) {
}
