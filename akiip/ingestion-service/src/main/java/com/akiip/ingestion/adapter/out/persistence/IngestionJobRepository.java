package com.akiip.ingestion.adapter.out.persistence;

import com.akiip.ingestion.domain.JobStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IngestionJobRepository extends JpaRepository<IngestionJobEntity, UUID> {

    List<IngestionJobEntity> findBySourceIdOrderByCreatedAtDesc(UUID sourceId);

    List<IngestionJobEntity> findByStatusIn(List<JobStatus> statuses);

    /** Tenant-scoped read: another tenant's job id simply "does not exist" (404, not 403). */
    Optional<IngestionJobEntity> findByIdAndTenantId(UUID id, UUID tenantId);

    /** The job that first processed a version (returned again when the same file is re-uploaded). */
    Optional<IngestionJobEntity> findFirstByDocumentVersionIdOrderByCreatedAtAsc(UUID documentVersionId);

    /** Jobs of a deleted document that are still waiting or running (they get CANCELLED). */
    List<IngestionJobEntity> findByDocumentVersionIdInAndStatusIn(Collection<UUID> versionIds,
                                                                 Collection<JobStatus> statuses);
}
