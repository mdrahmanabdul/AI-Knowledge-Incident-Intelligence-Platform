package com.akiip.ingestion.adapter.out.persistence;

import com.akiip.ingestion.domain.DocumentStatus;
import com.akiip.ingestion.domain.VersionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentVersionRepository extends JpaRepository<DocumentVersionEntity, UUID> {

    /** Duplicate check: same document, same SHA-256 => nothing changed, skip processing. */
    boolean existsByDocumentIdAndContentHash(UUID documentId, String contentHash);

    Optional<DocumentVersionEntity> findFirstByDocumentIdOrderByVersionNoDesc(UUID documentId);

    List<DocumentVersionEntity> findByDocumentIdOrderByVersionNoAsc(UUID documentId);

    /**
     * Raw files are stored by content hash, so two documents can share one object. The purge only
     * deletes a raw file when no other, not-deleted version still points at it.
     */
    boolean existsByRawObjectKeyAndIdNotInAndStatusNot(String rawObjectKey, Collection<UUID> excludedVersionIds,
                                                       VersionStatus status);

    /**
     * Dedupe: is this exact content (SHA-256) already the CURRENT version of any active document
     * in the tenant? Older versions don't count, so reverting a file to earlier content still creates
     * a new version. A FAILED version doesn't count either: uploading the same file again is how a
     * user retries it.
     */
    @Query("""
            select v from DocumentVersionEntity v, DocumentEntity d
            where d.currentVersionId = v.id
              and d.tenantId = :tenantId
              and d.status = :status
              and v.contentHash = :contentHash
              and v.status <> :failed
            order by v.ingestedAt asc
            """)
    List<DocumentVersionEntity> findCurrentVersionsWithHash(@Param("tenantId") UUID tenantId,
                                                            @Param("contentHash") String contentHash,
                                                            @Param("status") DocumentStatus status,
                                                            @Param("failed") VersionStatus failed);
}
