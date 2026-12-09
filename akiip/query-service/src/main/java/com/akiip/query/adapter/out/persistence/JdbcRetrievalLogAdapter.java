package com.akiip.query.adapter.out.persistence;

import com.akiip.query.application.port.out.RetrievalLogPort;
import com.akiip.query.application.search.SearchOutcome;
import com.akiip.query.application.search.SearchResultItem;
import com.akiip.query.domain.search.FusedHit;
import com.akiip.query.domain.search.SearchFilter;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes one retrieval_log row per search (table from migration V5). Only ids and ranks, no chunk text. */
@Repository
class JdbcRetrievalLogAdapter implements RetrievalLogPort {

    private static final String INSERT = """
            INSERT INTO retrieval_log (id, tenant_id, user_subject, query_text, mode, filters, keyword_hits,
                                       vector_hits, reranked, rerank_fallback, abstained, top_score, results,
                                       timings, latency_ms)
            VALUES (:id, :tenantId, :userSubject, :queryText, :mode, CAST(:filters AS jsonb), :keywordHits,
                    :vectorHits, :reranked, :rerankFallback, :abstained, :topScore, CAST(:results AS jsonb),
                    CAST(:timings AS jsonb), :latencyMs)
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    JdbcRetrievalLogAdapter(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void save(String userSubject, SearchFilter filter, SearchOutcome outcome) {
        Map<String, Object> filters = new LinkedHashMap<>();
        if (!filter.docTypes().isEmpty()) {
            filters.put("docTypes", filter.docTypes().stream().sorted().toList());
        }
        List<Map<String, Object>> results = outcome.results().stream().map(JdbcRetrievalLogAdapter::result).toList();

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", outcome.retrievalLogId())
                .addValue("tenantId", filter.tenantId())
                .addValue("userSubject", userSubject == null ? "unknown" : userSubject)
                .addValue("queryText", outcome.query())
                .addValue("mode", outcome.mode().name())
                .addValue("filters", json.writeValueAsString(filters))
                .addValue("keywordHits", outcome.keywordHits())
                .addValue("vectorHits", outcome.vectorHits())
                .addValue("reranked", outcome.reranked())
                .addValue("rerankFallback", outcome.rerankFallback())
                .addValue("abstained", outcome.abstained())
                .addValue("topScore", outcome.topScore())
                .addValue("results", json.writeValueAsString(results))
                .addValue("timings", json.writeValueAsString(outcome.timingsMs()))
                .addValue("latencyMs", (int) Math.min(Integer.MAX_VALUE, outcome.latencyMs()));
        jdbc.update(INSERT, params);
    }

    private static Map<String, Object> result(SearchResultItem item) {
        FusedHit hit = item.hit();
        Map<String, Object> row = new LinkedHashMap<>();   // LinkedHashMap: nulls allowed, order kept
        row.put("rank", item.rank());
        row.put("chunkId", hit.chunk().chunkId().toString());
        row.put("documentId", hit.chunk().documentId().toString());
        row.put("keywordRank", hit.keywordRank());
        row.put("vectorRank", hit.vectorRank());
        row.put("fusedRank", hit.fusedRank());
        row.put("rrfScore", hit.rrfScore());
        row.put("rerankScore", item.rerankScore());
        return row;
    }
}
