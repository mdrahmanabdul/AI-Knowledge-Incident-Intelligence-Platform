package com.akiip.ingestion.adapter.out.persistence;

import com.akiip.ingestion.domain.DocType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<DocumentEntity, UUID> {

    /** "Have we seen this source document before?" (unique key in the schema). */
    Optional<DocumentEntity> findByTenantIdAndSourceIdAndExternalId(UUID tenantId, UUID sourceId, String externalId);

    /**
     * Same lookup, but locks the row (SELECT ... FOR UPDATE) until the transaction ends.
     * Two uploads of a new version of the same file then run one after the other,
     * so they can't both pick version_no = N+1.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select d from DocumentEntity d
            where d.tenantId = :tenantId and d.sourceId = :sourceId and d.externalId = :externalId
            """)
    Optional<DocumentEntity> findForUpdate(@Param("tenantId") UUID tenantId,
                                           @Param("sourceId") UUID sourceId,
                                           @Param("externalId") String externalId);

    List<DocumentEntity> findByTenantIdAndDocType(UUID tenantId, DocType docType);

    /** Tenant-scoped: another tenant's document simply "does not exist". */
    Optional<DocumentEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
