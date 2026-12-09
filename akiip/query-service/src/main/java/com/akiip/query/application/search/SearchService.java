package com.akiip.query.application.search;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.commons.redaction.RedactionResult;
import com.akiip.commons.security.CurrentUser;
import com.akiip.query.application.port.out.ChunkSearchPort;
import com.akiip.query.application.port.out.QueryEmbeddingPort;
import com.akiip.query.application.port.out.RerankPort;
import com.akiip.query.application.port.out.RerankUnavailableException;
import com.akiip.query.application.port.out.RetrievalLogPort;
import com.akiip.query.domain.search.ChunkHit;
import com.akiip.query.domain.search.FusedHit;
import com.akiip.query.domain.search.ReciprocalRankFusion;
import com.akiip.query.domain.search.SearchFilter;
import com.akiip.query.domain.search.SearchMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Hybrid search (Days 10-12):
 * <pre>
 *  question -> redact PII -> keyword search (top 50) --+
 *                         -> embed -> vector search (top 50) --+--> RRF fusion (top 50) -> rerank -> top 8
 *                                                                                         \-> retrieval_log
 * </pre>
 * Degrades instead of failing: if the embedding model is down, a HYBRID search returns keyword
 * results with a warning; if the reranker is down or slow, the fused order is returned
 * (reranked=false, rerankFallback says why).
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    private final ChunkSearchPort chunks;
    private final QueryEmbeddingPort embeddings;
    private final RerankPort reranker;
    private final RetrievalLogPort retrievalLog;
    private final PiiRedactor redactor;
    private final SearchProperties properties;

    public SearchService(ChunkSearchPort chunks, QueryEmbeddingPort embeddings, RerankPort reranker,
                         RetrievalLogPort retrievalLog, PiiRedactor redactor, SearchProperties properties) {
        this.chunks = chunks;
        this.embeddings = embeddings;
        this.reranker = reranker;
        this.retrievalLog = retrievalLog;
        this.redactor = redactor;
        this.properties = properties;
    }

    public SearchOutcome search(CurrentUser user, SearchCommand command) {
        long start = System.nanoTime();
        String rawQuery = validQuery(command.query());
        SearchMode mode = command.mode() == null ? SearchMode.HYBRID : command.mode();
        SearchFilter filter = new SearchFilter(user.tenantId(), validDocTypes(command.docTypes()), user.groups());
        boolean rerankRequested = command.rerank() == null ? reranker.enabled() : command.rerank();
        int resultCount = resultCount(command.limit(), rerankRequested);

        // 1. Personal data in the question is replaced exactly like in the documents (same HMAC key),
        //    so it can still match their placeholders, and never reaches the model or the log.
        RedactionResult redaction = redactor.redact(rawQuery);
        String query = redaction.text();

        Map<String, Long> timings = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();

        // 2. Keyword search (exact words, error codes)
        List<ChunkHit> keywordHits = List.of();
        if (mode.usesKeyword()) {
            long t = System.nanoTime();
            keywordHits = chunks.keywordSearch(filter, query, properties.candidates());
            timings.put("keyword", millisSince(t));
        }

        // 3. Vector search (meaning). The embedding model is a separate process that can be down.
        List<ChunkHit> vectorHits = List.of();
        if (mode.usesVector()) {
            long t = System.nanoTime();
            float[] queryVector;
            try {
                queryVector = embeddings.embedQuery(query);
            } catch (RuntimeException e) {
                if (mode == SearchMode.VECTOR) {
                    throw new SearchUnavailableException("The embedding model is not reachable, so vector "
                            + "search cannot run. Try mode KEYWORD, or start Ollama.", e);
                }
                log.warn("Embedding the query failed, continuing with keyword search only: {}", e.toString());
                warnings.add("Vector search skipped: the embedding model is not reachable. "
                        + "Results come from keyword search only.");
                queryVector = null;
            }
            timings.put("embed", millisSince(t));
            if (queryVector != null) {
                t = System.nanoTime();
                vectorHits = chunks.vectorSearch(filter, queryVector, properties.candidates());
                timings.put("vector", millisSince(t));
            }
        }

        // 4. Fuse the two rankings (with one list, fusion simply keeps its order)
        List<FusedHit> fused = ReciprocalRankFusion.fuse(
                keywordHits, vectorHits, properties.rrfK(), properties.candidates());

        // 5. Rerank the fused candidates, or keep the fused order
        List<SearchResultItem> results;
        boolean reranked = false;
        String rerankFallback = null;
        Double topScore = null;
        boolean abstained = false;
        if (rerankRequested && !fused.isEmpty()) {
            long t = System.nanoTime();
            try {
                results = rerank(query, fused, resultCount);
                reranked = true;
                topScore = results.getFirst().rerankScore();
                abstained = topScore < properties.abstainBelow();
            } catch (RerankUnavailableException e) {
                log.warn("Reranking skipped, returning the fused order: {}", e.getMessage());
                rerankFallback = e.getMessage();
                results = fusedOrder(fused, resultCount);
            }
            timings.put("rerank", millisSince(t));
        } else {
            results = fusedOrder(fused, resultCount);
        }
        if (fused.isEmpty()) {
            abstained = true;   // nothing found at all: also "do not answer"
        }

        SearchOutcome outcome = new SearchOutcome(UUID.randomUUID(), query, redaction.total() > 0, mode, results,
                keywordHits.size(), vectorHits.size(), reranked, rerankFallback, abstained, topScore,
                List.copyOf(warnings), Map.copyOf(timings), millisSince(start));
        saveLog(user, filter, outcome);
        return outcome;
    }

    private List<SearchResultItem> rerank(String query, List<FusedHit> fused, int resultCount) {
        List<String> texts = fused.stream().map(hit -> hit.chunk().textForRanking()).toList();
        List<Double> scores = reranker.score(query, texts);
        if (scores.size() != fused.size()) {
            throw new RerankUnavailableException("Reranker returned " + scores.size() + " scores for "
                    + fused.size() + " texts");
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < fused.size(); i++) {
            order.add(i);
        }
        // highest score first; equal scores keep the fused order
        order.sort(Comparator.comparingDouble((Integer i) -> scores.get(i)).reversed()
                .thenComparingInt(i -> fused.get(i).fusedRank()));
        List<SearchResultItem> results = new ArrayList<>();
        for (int i = 0; i < order.size() && i < resultCount; i++) {
            int index = order.get(i);
            results.add(new SearchResultItem(i + 1, fused.get(index), scores.get(index)));
        }
        return results;
    }

    private static List<SearchResultItem> fusedOrder(List<FusedHit> fused, int resultCount) {
        List<SearchResultItem> results = new ArrayList<>();
        for (int i = 0; i < fused.size() && i < resultCount; i++) {
            results.add(new SearchResultItem(i + 1, fused.get(i), null));
        }
        return results;
    }

    /** A failing log write must not fail the search the user is waiting for. */
    private void saveLog(CurrentUser user, SearchFilter filter, SearchOutcome outcome) {
        try {
            retrievalLog.save(user.subject(), filter, outcome);
        } catch (RuntimeException e) {
            log.warn("Could not write retrieval_log {}: {}", outcome.retrievalLogId(), e.toString());
        }
    }

    private String validQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new InvalidSearchRequestException("'query' must not be empty.");
        }
        String trimmed = query.strip();
        if (trimmed.length() > properties.maxQueryLength()) {
            throw new InvalidSearchRequestException(
                    "'query' is longer than " + properties.maxQueryLength() + " characters.");
        }
        return trimmed;
    }

    private static Set<String> validDocTypes(Set<String> docTypes) {
        if (docTypes == null || docTypes.isEmpty()) {
            return Set.of();
        }
        Set<String> valid = new LinkedHashSet<>();
        for (String docType : docTypes) {
            String normalised = docType == null ? "" : docType.strip().toUpperCase(Locale.ROOT);
            if (!SearchFilter.DOC_TYPES.contains(normalised)) {
                throw new InvalidSearchRequestException("Unknown docType '" + docType + "'. Allowed: "
                        + SearchFilter.DOC_TYPES.stream().sorted().toList());
            }
            valid.add(normalised);
        }
        return valid;
    }

    private int resultCount(Integer limit, boolean rerankRequested) {
        if (limit == null) {
            return rerankRequested ? properties.finalResults() : properties.candidates();
        }
        if (limit < 1 || limit > properties.candidates()) {
            throw new InvalidSearchRequestException("'limit' must be between 1 and " + properties.candidates() + ".");
        }
        return limit;
    }

    private static long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
