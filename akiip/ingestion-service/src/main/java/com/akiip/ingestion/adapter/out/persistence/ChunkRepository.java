package com.akiip.ingestion.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ChunkRepository extends JpaRepository<ChunkEntity, UUID> {

    List<ChunkEntity> findByDocumentVersionIdOrderByOrdinalAsc(UUID documentVersionId);

    long countByDocumentIdAndLatestTrue(UUID documentId);

    long countByDocumentVersionId(UUID documentVersionId);

    /** A new version was chunked: chunks of all older versions stop being "latest" (search skips them). */
    @Modifying
    @Query("""
            update ChunkEntity c set c.latest = false
            where c.documentId = :documentId and c.documentVersionId <> :versionId and c.latest = true
            """)
    int markOlderVersionsSuperseded(@Param("documentId") UUID documentId, @Param("versionId") UUID versionId);

    /** Delete step 1 ("hide"): none of the document's chunks is searchable any more. Instant, reversible. */
    @Modifying
    @Query("update ChunkEntity c set c.latest = false where c.documentId = :documentId and c.latest = true")
    int hideAllOfDocument(@Param("documentId") UUID documentId);

    List<ChunkEntity> findByDocumentVersionIdIn(Collection<UUID> versionIds);

    /** Day 27: an earlier chunk of the document with the same text that already has a context prefix. */
    java.util.Optional<ChunkEntity> findFirstByDocumentIdAndContentHashAndContextPrefixIsNotNull(UUID documentId,
                                                                                               String contentHash);

    /** Delete step 2 ("purge"): the rows are gone; their chunk_embedding rows go with them (ON DELETE CASCADE). */
    @Modifying
    @Query("delete from ChunkEntity c where c.documentVersionId in :versionIds")
    int deleteByVersionIds(@Param("versionIds") Collection<UUID> versionIds);
}
