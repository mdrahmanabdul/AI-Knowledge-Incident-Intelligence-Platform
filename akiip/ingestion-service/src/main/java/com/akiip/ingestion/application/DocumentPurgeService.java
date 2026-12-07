package com.akiip.ingestion.application;

import com.akiip.ingestion.adapter.out.persistence.ChunkEntity;
import com.akiip.ingestion.adapter.out.persistence.ChunkRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.EmbeddingStore;
import com.akiip.ingestion.application.events.EventPayloads;
import com.akiip.ingestion.application.port.out.ObjectStoragePort;
import com.akiip.ingestion.domain.ChunkLevel;
import com.akiip.ingestion.domain.VersionStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Day 9 delete, step 2 of 2 ("delete"): handles one {@code document.deleted.v1} event.
 * <pre>
 * 1. database   delete the chunk rows of the deleted versions (their vectors go with them) and the
 *               matching embedding_cache rows; decide which raw files nobody else uses
 * 2. storage    delete parsed JSON files and unused raw files from object storage
 * </pre>
 * Only the versions named in the event are purged: if the document was re-uploaded in the meantime,
 * its new version is untouched. Every step is safe to repeat, so a retry after a crash just finishes
 * the job. The document and version rows stay (status DELETED) as an audit trail, without content.
 */
@Service
public class DocumentPurgeService {

    private static final Logger log = LoggerFactory.getLogger(DocumentPurgeService.class);

    private final ChunkRepository chunks;
    private final DocumentVersionRepository versions;
    private final EmbeddingStore embeddingStore;
    private final ObjectStoragePort storage;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    public DocumentPurgeService(ChunkRepository chunks, DocumentVersionRepository versions,
                                EmbeddingStore embeddingStore, ObjectStoragePort storage,
                                TransactionTemplate transaction, JsonMapper json) {
        this.chunks = chunks;
        this.versions = versions;
        this.embeddingStore = embeddingStore;
        this.storage = storage;
        this.transaction = transaction;
        this.json = json;
    }

    public void handleDeletedDocumentEvent(String payload) {
        Map<String, Object> event = EventPayloads.read(json, payload);
        UUID documentId = EventPayloads.uuid(event, "documentId");
        List<UUID> versionIds = EventPayloads.strings(event, "versionIds").stream().map(UUID::fromString).toList();
        List<String> rawKeys = EventPayloads.strings(event, "rawObjectKeys");
        List<String> parsedKeys = EventPayloads.strings(event, "parsedObjectKeys");
        if (versionIds.isEmpty()) {
            return;
        }

        // 1. database (one transaction)
        PurgePlan plan = transaction.execute(status -> purgeRows(versionIds, rawKeys));

        // 2. object storage (after the commit; deleting a missing object is fine, so retries are safe)
        for (String key : parsedKeys) {
            storage.delete(key);
        }
        for (String key : plan.unusedRawKeys()) {
            storage.delete(key);
        }
        log.info("Purged document {}: {} chunk(s), {} cached vector(s), {} parsed file(s), {} raw file(s)",
                documentId, plan.deletedChunks(), plan.deletedCacheRows(), parsedKeys.size(),
                plan.unusedRawKeys().size());
    }

    private record PurgePlan(int deletedChunks, int deletedCacheRows, List<String> unusedRawKeys) {
    }

    private PurgePlan purgeRows(List<UUID> versionIds, List<String> rawKeys) {
        // the cache key of every embedded chunk = hash of the exact text that was sent to the model
        Set<String> cacheHashes = new LinkedHashSet<>();
        for (ChunkEntity chunk : chunks.findByDocumentVersionIdIn(versionIds)) {
            if (chunk.getChunkLevel() != ChunkLevel.PARENT) {
                cacheHashes.add(EmbedDocumentService.sha256(EmbedDocumentService.embeddingText(chunk)));
            }
        }
        int deletedChunks = chunks.deleteByVersionIds(versionIds);
        int deletedCacheRows = embeddingStore.deleteCached(cacheHashes);

        // raw files are stored by content hash: keep any that another (non-deleted) version still uses
        List<String> unusedRawKeys = new ArrayList<>();
        for (String key : rawKeys) {
            if (!versions.existsByRawObjectKeyAndIdNotInAndStatusNot(key, versionIds, VersionStatus.DELETED)) {
                unusedRawKeys.add(key);
            }
        }
        return new PurgePlan(deletedChunks, deletedCacheRows, unusedRawKeys);
    }
}
