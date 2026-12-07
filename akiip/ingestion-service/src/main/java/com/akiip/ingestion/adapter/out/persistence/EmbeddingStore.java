package com.akiip.ingestion.adapter.out.persistence;

import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Plain SQL for the two bulk vector operations (faster and simpler than JPA for hundreds of rows):
 * the embedding cache, and writing chunk embeddings. Vectors travel as pgvector text "[0.1,0.2,...]".
 * Joins the surrounding Spring transaction when there is one.
 */
@Repository
public class EmbeddingStore {

    private final NamedParameterJdbcTemplate jdbc;

    public EmbeddingStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Cached vectors for these text hashes (only the ones we have). */
    public Map<String, float[]> findCached(String model, Collection<String> contentHashes) {
        Map<String, float[]> found = new HashMap<>();
        if (contentHashes.isEmpty()) {
            return found;
        }
        jdbc.query("""
                SELECT content_hash, embedding::text AS embedding
                FROM embedding_cache
                WHERE model = :model AND content_hash IN (:hashes)
                """,
                new MapSqlParameterSource().addValue("model", model).addValue("hashes", contentHashes),
                (RowCallbackHandler) row -> found.put(row.getString("content_hash"),
                        ChunkEmbeddingEntity.fromVectorLiteral(row.getString("embedding"))));
        return found;
    }

    /** Remembers new vectors. Already cached (e.g. by a parallel worker) = ignored. */
    public void cache(String model, Map<String, float[]> vectorsByHash) {
        List<MapSqlParameterSource> rows = new ArrayList<>();
        vectorsByHash.forEach((hash, vector) -> rows.add(new MapSqlParameterSource()
                .addValue("hash", hash)
                .addValue("model", model)
                .addValue("embedding", ChunkEmbeddingEntity.toVectorLiteral(vector))));
        jdbc.batchUpdate("""
                INSERT INTO embedding_cache (content_hash, model, embedding)
                VALUES (:hash, :model, cast(:embedding AS vector))
                ON CONFLICT (content_hash, model) DO NOTHING
                """, rows.toArray(MapSqlParameterSource[]::new));
    }

    /**
     * Forgets cached vectors (document purge). Another document with identical text just misses the
     * cache once and is embedded again; its existing chunk vectors are not affected.
     */
    public int deleteCached(Collection<String> contentHashes) {
        if (contentHashes.isEmpty()) {
            return 0;
        }
        return jdbc.update("DELETE FROM embedding_cache WHERE content_hash IN (:hashes)",
                new MapSqlParameterSource("hashes", contentHashes));
    }

    /** Writes one vector per chunk. A chunk that already has one (duplicate event) keeps it. */
    public void saveChunkEmbeddings(String model, Map<UUID, float[]> vectorsByChunkId) {
        List<MapSqlParameterSource> rows = new ArrayList<>();
        vectorsByChunkId.forEach((chunkId, vector) -> rows.add(new MapSqlParameterSource()
                .addValue("chunkId", chunkId)
                .addValue("model", model)
                .addValue("embedding", ChunkEmbeddingEntity.toVectorLiteral(vector))));
        jdbc.batchUpdate("""
                INSERT INTO chunk_embedding (chunk_id, embedding, model)
                VALUES (:chunkId, cast(:embedding AS vector), :model)
                ON CONFLICT (chunk_id) DO NOTHING
                """, rows.toArray(MapSqlParameterSource[]::new));
    }
}
