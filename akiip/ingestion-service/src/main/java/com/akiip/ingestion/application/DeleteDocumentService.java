package com.akiip.ingestion.application;

import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.ingestion.adapter.out.persistence.ChunkRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobEntity;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobRepository;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventEntity;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventRepository;
import com.akiip.ingestion.application.events.EventTypes;
import com.akiip.ingestion.domain.DocumentStatus;
import com.akiip.ingestion.domain.JobStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Day 9 delete, step 1 of 2 ("hide"), inside the DELETE request, in ONE transaction:
 * <pre>
 * document         -> DELETED (deleted_at set)
 * every version    -> DELETED (pipeline workers skip it from now on)
 * every chunk      -> is_latest = false (gone from search the moment this commits)
 * running jobs     -> CANCELLED
 * outbox           -> document.deleted.v1 (with the version ids and object keys to purge)
 * </pre>
 * Step 2 ("delete") happens in the background: {@link DocumentPurgeService}.
 * Hiding first makes the visible effect instant and atomic, while the slow, failure-prone work
 * (deleting rows in bulk, files in object storage) can be retried safely.
 */
@Service
public class DeleteDocumentService {

    /** Result of a delete request. alreadyDeleted = a repeated DELETE (idempotent). */
    public record Deletion(UUID documentId, int hiddenChunks, int cancelledJobs, boolean alreadyDeleted) {
    }

    private static final Logger log = LoggerFactory.getLogger(DeleteDocumentService.class);

    private final DocumentRepository documents;
    private final DocumentVersionRepository versions;
    private final ChunkRepository chunks;
    private final IngestionJobRepository jobs;
    private final OutboxEventRepository outbox;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    public DeleteDocumentService(DocumentRepository documents, DocumentVersionRepository versions,
                                 ChunkRepository chunks, IngestionJobRepository jobs, OutboxEventRepository outbox,
                                 TransactionTemplate transaction, JsonMapper json) {
        this.documents = documents;
        this.versions = versions;
        this.chunks = chunks;
        this.jobs = jobs;
        this.outbox = outbox;
        this.transaction = transaction;
        this.json = json;
    }

    /** @throws ResourceNotFoundException if the document doesn't exist in the caller's tenant */
    public Deletion delete(UUID tenantId, UUID documentId, String requestedBy) {
        return transaction.execute(status -> hide(tenantId, documentId, requestedBy));
    }

    private Deletion hide(UUID tenantId, UUID documentId, String requestedBy) {
        DocumentEntity document = documents.findByIdAndTenantId(documentId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Document", documentId));
        if (document.getStatus() == DocumentStatus.DELETED) {
            return new Deletion(documentId, 0, 0, true);
        }

        List<DocumentVersionEntity> allVersions = versions.findByDocumentIdOrderByVersionNoAsc(documentId);
        List<UUID> versionIds = allVersions.stream().map(DocumentVersionEntity::getId).toList();

        document.markDeleted();
        allVersions.forEach(DocumentVersionEntity::markDeleted);
        int hidden = chunks.hideAllOfDocument(documentId);

        String reason = json.writeValueAsString(Map.of("stage", "DELETE", "message",
                "Document deleted by " + requestedBy + " while this job was in progress"));
        List<IngestionJobEntity> unfinished = jobs.findByDocumentVersionIdInAndStatusIn(versionIds,
                List.of(JobStatus.QUEUED, JobStatus.RUNNING));
        unfinished.forEach(job -> job.cancel(reason));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("eventType", EventTypes.DOCUMENT_DELETED);
        payload.put("occurredAt", Instant.now().toString());
        payload.put("tenantId", tenantId.toString());
        payload.put("documentId", documentId.toString());
        payload.put("deletedBy", requestedBy);
        payload.put("versionIds", versionIds.stream().map(UUID::toString).toList());
        payload.put("rawObjectKeys", allVersions.stream().map(DocumentVersionEntity::getRawObjectKey)
                .filter(Objects::nonNull).distinct().toList());
        payload.put("parsedObjectKeys", allVersions.stream().map(DocumentVersionEntity::getParsedObjectKey)
                .filter(Objects::nonNull).toList());
        outbox.save(new OutboxEventEntity(UploadDocumentService.AGGREGATE_TYPE, documentId,
                EventTypes.DOCUMENT_DELETED, json.writeValueAsString(payload)));

        log.info("Document {} deleted by {}: {} chunk(s) hidden, {} job(s) cancelled, purge queued",
                documentId, requestedBy, hidden, unfinished.size());
        return new Deletion(documentId, hidden, unfinished.size(), false);
    }
}
