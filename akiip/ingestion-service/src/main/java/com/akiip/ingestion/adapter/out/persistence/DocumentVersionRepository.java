package com.akiip.ingestion.adapter.out.persistence;

import com.akiip.ingestion.domain.DocumentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentVersionRepository extends JpaRepository<DocumentVersionEntity, UUID> {

    /** Duplicate check: same document, same SHA-256 => nothing changed, skip processing. */
    boolean existsByDocumentIdAndContentHash(UUID documentId, String contentHash);

    Optional<DocumentVersionEntity> findFirstByDocumentIdOrderByVersionNoDesc(UUID documentId);

    List<DocumentVersionEntity> findByDocumentIdOrderByVersionNoAsc(UUID documentId);

    /**
     * Day 5 dedupe: is this exact content (SHA-256) already the CURRENT version of any
     * active document in the tenant? Older versions don't count, so reverting a file
     * to earlier content still creates a new version.
     */
    @Query("""
            select v from DocumentVersionEntity v, DocumentEntity d
            where d.currentVersionId = v.id
              and d.tenantId = :tenantId
              and d.status = :status
              and v.contentHash = :contentHash
            order by v.ingestedAt asc
            """)
    List<DocumentVersionEntity> findCurrentVersionsWithHash(@Param("tenantId") UUID tenantId,
                                                            @Param("contentHash") String contentHash,
                                                            @Param("status") DocumentStatus status);
}
