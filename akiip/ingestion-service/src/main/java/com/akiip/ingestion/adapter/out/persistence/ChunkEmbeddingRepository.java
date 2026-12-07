package com.akiip.ingestion.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ChunkEmbeddingRepository extends JpaRepository<ChunkEmbeddingEntity, UUID> {

    /**
     * Nearest-neighbour search: the k chunks of a tenant whose embedding is closest to the query vector.
     * {@code <=>} is pgvector's cosine-distance operator (smaller = more similar), served by the HNSW index.
     * Only searchable chunks count: the latest version of an ACTIVE document (Day 9: deleted documents
     * disappear from search immediately). Day 10 replaces this with the full hybrid search.
     *
     * @param queryVector pgvector literal, see {@link ChunkEmbeddingEntity#toVectorLiteral(float[])}
     */
    @Query(value = """
            SELECT ce.chunk_id
            FROM chunk_embedding ce
            JOIN chunk c ON c.id = ce.chunk_id
            JOIN document d ON d.id = c.document_id
            WHERE c.tenant_id = :tenantId AND c.is_latest AND d.status = 'ACTIVE'
            ORDER BY ce.embedding <=> cast(:queryVector AS vector)
            LIMIT :k
            """, nativeQuery = true)
    List<UUID> findNearestChunkIds(@Param("tenantId") UUID tenantId, @Param("queryVector") String queryVector,
                                   @Param("k") int k);
}
