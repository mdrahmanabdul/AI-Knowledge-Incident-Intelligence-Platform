package com.akiip.ingestion.application;

import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.ingestion.adapter.out.persistence.DocumentEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobEntity;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobRepository;
import com.akiip.ingestion.application.port.in.GetIngestionJobUseCase;
import com.akiip.ingestion.application.port.in.IngestionJobView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class IngestionJobQueryService implements GetIngestionJobUseCase {

    private final IngestionJobRepository jobs;
    private final DocumentVersionRepository versions;
    private final DocumentRepository documents;

    public IngestionJobQueryService(IngestionJobRepository jobs, DocumentVersionRepository versions,
                                    DocumentRepository documents) {
        this.jobs = jobs;
        this.versions = versions;
        this.documents = documents;
    }

    @Override
    @Transactional(readOnly = true)
    public IngestionJobView getJob(UUID tenantId, UUID jobId) {
        IngestionJobEntity job = jobs.findByIdAndTenantId(jobId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Ingestion job", jobId));

        DocumentVersionEntity version = job.getDocumentVersionId() == null
                ? null
                : versions.findById(job.getDocumentVersionId()).orElse(null);
        DocumentEntity document = version == null
                ? null
                : documents.findById(version.getDocumentId()).orElse(null);

        return new IngestionJobView(
                job.getId(),
                job.getType().name(),
                job.getStatus().name(),
                document == null ? null : document.getId(),
                document == null ? null : document.getTitle(),
                version == null ? null : version.getId(),
                version == null ? null : version.getVersionNo(),
                version == null ? null : version.getStatus().name(),
                job.getDocsSeen(),
                job.getDocsChanged(),
                job.getChunksIndexed(),
                job.getErrorCount(),
                job.getErrorSample(),
                job.getCreatedAt(),
                job.getStartedAt(),
                job.getFinishedAt());
    }
}
