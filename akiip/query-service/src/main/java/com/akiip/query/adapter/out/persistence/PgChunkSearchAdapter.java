package com.akiip.query.adapter.out.persistence;

import com.akiip.query.application.port.out.ChunkSearchPort;
import com.akiip.query.application.port.out.QueryEmbeddingPort;
import com.akiip.query.application.search.SearchProperties;
import com.akiip.query.domain.search.ChunkHit;
import com.akiip.query.domain.search.SearchFilter;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * {@link ChunkSearchPort} on PostgreSQL: full-text search (chunk.search_tsv, migration V4) and
 * pgvector cosine distance on chunk_embedding (HNSW index, migration V3).
 *
 * <p>Both queries apply the same visibility rules: caller's tenant, current version only
 * (is_latest), document ACTIVE (deleted documents disappear at once, Day 9), no PARENT chunks,
 * optional document types, and (Day 17) the document's group restriction: a document with allowed_groups is only
 * visible to members of one of those groups.
 */
@Repository
class PgChunkSearchAdapter implements ChunkSearchPort {

    private static final String VISIBLE = """
            c.tenant_id = :tenantId
              AND c.is_latest
              AND c.chunk_level <> 'PARENT'
              AND d.status = 'ACTIVE'
              AND (cardinality(d.allowed_groups) = 0 OR d.allowed_groups && CAST(:groups AS TEXT[]))
            """;

    private static final String DOC_TYPE_FILTER = " AND d.doc_type IN (:docTypes)";

    private static final String COLUMNS = """
            c.id, c.document_id, c.parent_chunk_id, d.title, d.doc_type, c.section_path, c.content""";

    /**
     * Words of the query, OR-ed: "how to fix ledger consumer lag" must also find chunks that only
     * mention "consumer lag". plainto_tsquery builds 'fix' & 'ledger' & 'consum' & 'lag' (stems,
     * stop words removed); we turn every AND/phrase operator into OR, and ts_rank then rewards chunks
     * that contain more of the words, rarer words and words in weight-A parts (section path, codes).
     * akiip_search_text (V4) normalises the query exactly like the chunks: ERR-1042 -> ERR 1042.
     */
    private static final String KEYWORD_SQL = """
            WITH q AS (
                SELECT CAST(regexp_replace(
                           CAST(plainto_tsquery('english', akiip_search_text(:query)) AS TEXT),
                           ' (&|<->|<[0-9]+>) ', ' | ', 'g') AS TSQUERY) AS query
            )
            SELECT %s, ts_rank(c.search_tsv, q.query, 1) AS score
            FROM q, chunk c
            JOIN document d ON d.id = c.document_id
            WHERE %s %s
              AND c.search_tsv @@ q.query
            ORDER BY score DESC, c.id
            LIMIT :limit
            """;

    /**
     * Nearest chunks by cosine distance ({@code <=>}, 0 = same direction). With filters, a plain HNSW
     * scan can return fewer than LIMIT rows: it takes the ef_search nearest vectors first and only then
     * drops the ones the WHERE clause rejects. pgvector 0.8 "iterative scans" keep searching the graph
     * until LIMIT rows pass the filter. relaxed_order may return rows slightly out of order, so the
     * MATERIALIZED CTE + outer ORDER BY sorts them exactly (pattern from the pgvector README).
     */
    private static final String VECTOR_SQL = """
            WITH nearest AS MATERIALIZED (
                SELECT %s, ce.embedding <=> CAST(:vector AS vector) AS distance
                FROM chunk_embedding ce
                JOIN chunk c ON c.id = ce.chunk_id
                JOIN document d ON d.id = c.document_id
                WHERE %s %s
                ORDER BY ce.embedding <=> CAST(:vector AS vector)
                LIMIT :limit
            )
            SELECT *, 1 - distance AS score FROM nearest ORDER BY distance, id
            """;

    private static final RowMapper<ChunkHit> HIT = (rs, row) -> new ChunkHit(
            rs.getObject("id", UUID.class),
            rs.getObject("document_id", UUID.class),
            rs.getObject("parent_chunk_id", UUID.class),
            rs.getString("title"),
            rs.getString("doc_type"),
            rs.getString("section_path"),
            rs.getString("content"),
            rs.getDouble("score"));

    private final NamedParameterJdbcTemplate jdbc;
    private final int efSearch;

    PgChunkSearchAdapter(NamedParameterJdbcTemplate jdbc, SearchProperties properties) {
        this.jdbc = jdbc;
        this.efSearch = properties.hnswEfSearch();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChunkHit> keywordSearch(SearchFilter filter, String query, int limit) {
        MapSqlParameterSource params = parameters(filter, limit).addValue("query", query);
        return jdbc.query(KEYWORD_SQL.formatted(COLUMNS, VISIBLE, docTypeFilter(filter)), params, HIT);
    }

    /** One transaction, so the SET LOCAL settings apply to this query only and reset at commit. */
    @Override
    @Transactional(readOnly = true)
    public List<ChunkHit> vectorSearch(SearchFilter filter, float[] queryVector, int limit) {
        if (queryVector.length != QueryEmbeddingPort.DIMENSIONS) {
            throw new IllegalArgumentException("Query vector has " + queryVector.length + " dimensions, expected "
                    + QueryEmbeddingPort.DIMENSIONS);
        }
        jdbc.getJdbcTemplate().execute("SET LOCAL hnsw.iterative_scan = relaxed_order");
        jdbc.getJdbcTemplate().execute("SET LOCAL hnsw.ef_search = " + efSearch);   // validated int, not user input
        MapSqlParameterSource params = parameters(filter, limit).addValue("vector", vectorLiteral(queryVector));
        return jdbc.query(VECTOR_SQL.formatted(COLUMNS, VISIBLE, docTypeFilter(filter)), params, HIT);
    }

    private static MapSqlParameterSource parameters(SearchFilter filter, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tenantId", filter.tenantId())
                .addValue("groups", groupsLiteral(filter.groups()))
                .addValue("limit", limit);
        if (!filter.docTypes().isEmpty()) {
            params.addValue("docTypes", List.copyOf(filter.docTypes()));   // expanded to (?, ?, ...)
        }
        return params;
    }

    private static String docTypeFilter(SearchFilter filter) {
        return filter.docTypes().isEmpty() ? "" : DOC_TYPE_FILTER;
    }

    /** PostgreSQL array literal {"a","b"}; values are quoted so commas or braces cannot break it. */
    static String groupsLiteral(java.util.Set<String> groups) {
        StringBuilder text = new StringBuilder("{");
        for (String group : groups.stream().sorted().toList()) {
            if (text.length() > 1) {
                text.append(',');
            }
            text.append('"').append(group.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return text.append('}').toString();
    }

    /** pgvector's text form: [0.1,-0.2,...]. Float.toString never uses a locale's decimal comma. */
    static String vectorLiteral(float[] vector) {
        StringBuilder text = new StringBuilder(vector.length * 10).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (!Float.isFinite(vector[i])) {
                throw new IllegalArgumentException("Query vector contains " + vector[i] + " at position " + i);
            }
            if (i > 0) {
                text.append(',');
            }
            text.append(vector[i]);
        }
        return text.append(']').toString();
    }
}
