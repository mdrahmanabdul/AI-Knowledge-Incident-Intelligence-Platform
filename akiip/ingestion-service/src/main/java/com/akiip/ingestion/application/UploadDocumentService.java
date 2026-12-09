package com.akiip.ingestion.application;

import com.akiip.ingestion.adapter.out.persistence.DocumentEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobEntity;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobRepository;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventEntity;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventRepository;
import com.akiip.ingestion.adapter.out.persistence.SourceConnectorRepository;
import com.akiip.ingestion.adapter.out.persistence.TenantRepository;
import com.akiip.ingestion.application.UploadRejectedException.Reason;
import com.akiip.ingestion.application.events.EventTypes;
import com.akiip.ingestion.application.port.in.UploadDocumentCommand;
import com.akiip.ingestion.application.port.in.UploadDocumentUseCase;
import com.akiip.ingestion.application.port.in.UploadResult;
import com.akiip.ingestion.application.port.out.ObjectStoragePort;
import com.akiip.ingestion.domain.Classification;
import com.akiip.ingestion.domain.DocType;
import com.akiip.ingestion.domain.DocumentStatus;
import com.akiip.ingestion.domain.JobType;
import com.akiip.ingestion.domain.VersionStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Day 5: accept a file for ingestion.
 *
 * <pre>
 * 1. validate     name, type, size, tenant
 * 2. fingerprint  SHA-256 of the bytes
 * 3. dedupe       same content is already a current version in this tenant? -> return it, do nothing else
 * 4. store        raw bytes -> object storage, key = tenants/{tenant}/raw/{sha256}
 * 5. record       ONE database transaction: document + document_version + ingestion_job + outbox row
 * </pre>
 *
 * Why storage BEFORE the database: if step 5 fails we're left with an unused object (harmless,
 * and a retry reuses the same key). The other order could leave rows pointing at a file that
 * was never stored. Why NOT one big transaction around everything: we don't want to hold a
 * database connection open while a 50 MB file travels to object storage.
 */
@Service
public class UploadDocumentService implements UploadDocumentUseCase {

    static final String UPLOAD_SOURCE_NAME = "Manual uploads";
    static final String AGGREGATE_TYPE = "DOCUMENT";
    /** Also the Kafka topic the outbox relay publishes it to. */
    static final String EVENT_TYPE = EventTypes.DOCUMENT_RAW;

    private static final Logger log = LoggerFactory.getLogger(UploadDocumentService.class);

    private final ObjectStoragePort storage;
    private final TenantRepository tenants;
    private final SourceConnectorRepository sources;
    private final DocumentRepository documents;
    private final DocumentVersionRepository versions;
    private final IngestionJobRepository jobs;
    private final OutboxEventRepository outbox;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    public UploadDocumentService(ObjectStoragePort storage, TenantRepository tenants,
                                 SourceConnectorRepository sources, DocumentRepository documents,
                                 DocumentVersionRepository versions, IngestionJobRepository jobs,
                                 OutboxEventRepository outbox, TransactionTemplate transaction, JsonMapper json) {
        this.storage = storage;
        this.tenants = tenants;
        this.sources = sources;
        this.documents = documents;
        this.versions = versions;
        this.jobs = jobs;
        this.outbox = outbox;
        this.transaction = transaction;
        this.json = json;
    }

    @Override
    public UploadResult upload(UploadDocumentCommand command) {
        // 1. validate
        String filename = UploadedFiles.safeName(command.originalFilename());
        SupportedFileType fileType = SupportedFileType.fromFilename(filename);
        if (command.sizeBytes() <= 0) {
            throw new UploadRejectedException(Reason.EMPTY_FILE, "The uploaded file is empty.");
        }
        UUID tenantId = command.tenantId();
        if (!tenants.existsById(tenantId)) {
            throw new UploadRejectedException(Reason.UNKNOWN_TENANT,
                    "Tenant " + tenantId + " is not registered in AKIIP.");
        }

        // 2. fingerprint (first read of the file)
        String contentHash = UploadedFiles.sha256Hex(command.content());

        // 3. dedupe - cheap check before we spend time uploading
        Optional<UploadResult> duplicate = findDuplicate(tenantId, contentHash);
        if (duplicate.isPresent()) {
            log.info("Duplicate upload of '{}' (sha256 {}) -> existing document {}",
                    filename, contentHash, duplicate.get().documentId());
            return duplicate.get();
        }

        // 4. store the raw bytes (second read of the file)
        String objectKey = "tenants/" + tenantId + "/raw/" + contentHash;
        storage.put(objectKey, command.content(), command.sizeBytes(), fileType.mimeType());

        // 5. record everything in one transaction
        NewVersion request = new NewVersion(tenantId, command.uploadedBy(), filename,
                titleOrDefault(command.title(), filename),
                command.docType() == null ? DocType.OTHER : command.docType(),
                fileType.mimeType(), command.sizeBytes(), contentHash, objectKey,
                command.allowedGroups() == null ? null : DocumentAcl.validated(command.allowedGroups()));
        UploadResult result = transaction.execute(status -> recordNewVersion(request));
        log.info("Accepted '{}' as document {} v{} (job {})",
                filename, result.documentId(), result.versionNo(), result.ingestionJobId());
        return result;
    }

    private UploadResult recordNewVersion(NewVersion request) {
        UUID tenantId = request.tenantId();
        UUID sourceId = uploadSourceId(tenantId);

        // Re-check inside the transaction: someone may have uploaded the same bytes meanwhile.
        Optional<UploadResult> duplicate = findDuplicate(tenantId, request.contentHash());
        if (duplicate.isPresent()) {
            return duplicate.get();
        }

        // Same file name from the same source = same logical document -> new version.
        // The row lock makes concurrent new versions of one document wait for each other.
        DocumentEntity document = documents.findForUpdate(tenantId, sourceId, request.filename()).orElse(null);
        int versionNo;
        if (document == null) {
            document = documents.save(new DocumentEntity(tenantId, sourceId, request.filename(),
                    request.title(), request.docType(), request.mimeType(), Classification.INTERNAL));
            if (request.allowedGroups() != null) {
                document.setAllowedGroups(request.allowedGroups());
            }
            versionNo = 1;
        } else {
            if (document.getStatus() == DocumentStatus.DELETED) {
                document.restore();   // re-uploading a deleted file brings the document back as a new version
            }
            if (request.allowedGroups() != null) {
                document.setAllowedGroups(request.allowedGroups());   // Day 17: a new version can change who may read it
            }
            versionNo = versions.findFirstByDocumentIdOrderByVersionNoDesc(document.getId())
                    .map(latest -> latest.getVersionNo() + 1)
                    .orElse(1);
        }

        DocumentVersionEntity version = new DocumentVersionEntity(document.getId(), versionNo,
                request.contentHash(), request.objectKey(), request.sizeBytes());
        version.setAuthor(request.uploadedBy());
        version = versions.save(version);
        document.pointToVersion(version.getId());

        IngestionJobEntity job = new IngestionJobEntity(tenantId, sourceId, JobType.UPLOAD);
        job.attachVersion(version.getId());
        job = jobs.save(job);

        outbox.save(new OutboxEventEntity(AGGREGATE_TYPE, document.getId(), EVENT_TYPE,
                eventPayload(request, document, version, job)));

        return new UploadResult(document.getId(), version.getId(), versionNo, job.getId(),
                request.contentHash(), false);
    }

    /** Is this exact content already the current, not-failed version of an active document in the tenant? */
    private Optional<UploadResult> findDuplicate(UUID tenantId, String contentHash) {
        return versions.findCurrentVersionsWithHash(tenantId, contentHash, DocumentStatus.ACTIVE, VersionStatus.FAILED)
                .stream()
                .findFirst()
                .map(existing -> new UploadResult(
                        existing.getDocumentId(),
                        existing.getId(),
                        existing.getVersionNo(),
                        jobs.findFirstByDocumentVersionIdOrderByCreatedAtAsc(existing.getId())
                                .map(IngestionJobEntity::getId)
                                .orElse(null),
                        contentHash,
                        true));
    }

    /** Every tenant gets one "Manual uploads" source connector, created on first use. */
    private UUID uploadSourceId(UUID tenantId) {
        sources.insertUploadSourceIfAbsent(UUID.randomUUID(), tenantId, UPLOAD_SOURCE_NAME);
        return sources.findByTenantIdAndName(tenantId, UPLOAD_SOURCE_NAME)
                .orElseThrow(() -> new IllegalStateException("Upload source missing for tenant " + tenantId))
                .getId();
    }

    /**
     * The message the parse worker receives (via the outbox relay and Kafka). It carries everything the parser
     * needs, so it never has to call back into this service.
     */
    private String eventPayload(NewVersion request, DocumentEntity document,
                                DocumentVersionEntity version, IngestionJobEntity job) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("eventType", EVENT_TYPE);
        payload.put("occurredAt", Instant.now().toString());
        payload.put("tenantId", request.tenantId().toString());
        payload.put("documentId", document.getId().toString());
        payload.put("documentVersionId", version.getId().toString());
        payload.put("versionNo", version.getVersionNo());
        payload.put("ingestionJobId", job.getId().toString());
        payload.put("title", document.getTitle());
        payload.put("docType", document.getDocType().name());
        payload.put("fileName", request.filename());
        payload.put("mimeType", request.mimeType());
        payload.put("sizeBytes", request.sizeBytes());
        payload.put("contentHash", request.contentHash());
        payload.put("rawObjectKey", request.objectKey());
        payload.put("rawObjectUri", storage.uriFor(request.objectKey()));
        payload.put("uploadedBy", request.uploadedBy());
        return json.writeValueAsString(payload);
    }

    private static String titleOrDefault(String title, String filename) {
        return title == null || title.isBlank() ? UploadedFiles.withoutExtension(filename) : title.strip();
    }

    /** The validated inputs of step 5. */
    private record NewVersion(UUID tenantId, String uploadedBy, String filename, String title, DocType docType,
                              String mimeType, long sizeBytes, String contentHash, String objectKey,
                              java.util.Set<String> allowedGroups) {
    }
}
