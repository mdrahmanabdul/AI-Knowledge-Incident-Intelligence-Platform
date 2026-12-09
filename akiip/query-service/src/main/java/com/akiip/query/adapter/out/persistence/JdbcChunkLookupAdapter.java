package com.akiip.query.adapter.out.persistence;

import com.akiip.query.application.port.out.ChunkLookupPort;
import com.akiip.query.domain.answer.SourceChunk;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** {@link ChunkLookupPort} on PostgreSQL: chunks by id, always within the tenant (Days 13-14). */
@Repository
class JdbcChunkLookupAdapter implements ChunkLookupPort {

    private static final String SQL = """
            SELECT c.id, c.document_id, c.parent_chunk_id, c.chunk_level, d.title, d.doc_type, v.version_no,
                   c.section_path, c.content, c.page_no, c.is_latest, d.status, d.uri, d.allowed_groups
            FROM chunk c
            JOIN document d ON d.id = c.document_id
            JOIN document_version v ON v.id = c.document_version_id
            WHERE c.tenant_id = :tenantId AND c.id IN (:ids)
            """;

    private static final RowMapper<SourceChunk> ROW = (rs, row) -> new SourceChunk(
            rs.getObject("id", UUID.class),
            rs.getObject("document_id", UUID.class),
            rs.getObject("parent_chunk_id", UUID.class),
            rs.getString("chunk_level"),
            rs.getString("title"),
            rs.getString("doc_type"),
            (Integer) rs.getObject("version_no"),
            rs.getString("section_path"),
            rs.getString("content"),
            (Integer) rs.getObject("page_no"),
            rs.getBoolean("is_latest"),
            rs.getString("status"),
            rs.getString("uri"),
            groups(rs.getArray("allowed_groups")));

    private final NamedParameterJdbcTemplate jdbc;

    JdbcChunkLookupAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<UUID, SourceChunk> findByIds(UUID tenantId, Collection<UUID> chunkIds) {
        Map<UUID, SourceChunk> result = new LinkedHashMap<>();
        if (chunkIds.isEmpty()) {
            return result;
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("ids", List.copyOf(chunkIds));
        for (SourceChunk chunk : jdbc.query(SQL, params, ROW)) {
            result.put(chunk.id(), chunk);
        }
        return result;
    }

    static Set<String> groups(Array array) throws SQLException {
        if (array == null) {
            return Set.of();
        }
        return Set.copyOf(java.util.Arrays.asList((String[]) array.getArray()));
    }
}
