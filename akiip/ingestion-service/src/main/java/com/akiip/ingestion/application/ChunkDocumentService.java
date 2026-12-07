package com.akiip.ingestion.application;

import com.akiip.ingestion.adapter.out.persistence.ChunkEntity;
import com.akiip.ingestion.adapter.out.persistence.ChunkRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventEntity;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventRepository;
import com.akiip.ingestion.application.chunking.ChunkDraft;
import com.akiip.ingestion.application.chunking.DocumentChunker;
import com.akiip.ingestion.application.events.EventPayloads;
import com.akiip.ingestion.application.events.EventTypes;
import com.akiip.ingestion.application.events.ParsedDocumentEvent;
import com.akiip.ingestion.application.parsing.ParsedDocumentFile;
import com.akiip.ingestion.application.parsing.UnparseableDocumentException;
import com.akiip.ingestion.application.port.out.ObjectStoragePort;
import com.akiip.ingestion.domain.ChunkLevel;
import com.akiip.ingestion.domain.VersionStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Day 7 chunk worker: handles one {@code document.parsed.v1} event.
 *
 * <pre>
 * 1. check     version must be PARSED (CHUNKED or later = duplicate event -> skip)
 * 2. download  parsed JSON from object storage
 * 3. chunk     sections -> PARENT / CHILD chunks (or one chunk per OpenAPI operation)
 * 4. record    ONE transaction: all chunk rows, older versions' chunks no longer "latest",
 *              version -> CHUNKED, outbox row document.chunked.v1 (for embedding, Day 8)
 * </pre>
 *
 * Chunk ids are deterministic (document + version + level + ordinal), and step 4 is all-or-nothing,
 * so a retried or duplicated event can never create duplicate chunks.
 */
@Service
public class ChunkDocumentService {

    private static final Logger log = LoggerFactory.getLogger(ChunkDocumentService.class);

    private final ObjectStoragePort storage;
    private final DocumentChunker chunker;
    private final DocumentVersionRepository versions;
    private final ChunkRepository chunks;
    private final OutboxEventRepository outbox;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    public ChunkDocumentService(ObjectStoragePort storage, DocumentChunker chunker,
                                DocumentVersionRepository versions, ChunkRepository chunks,
                                OutboxEventRepository outbox, TransactionTemplate transaction, JsonMapper json) {
        this.storage = storage;
        this.chunker = chunker;
        this.versions = versions;
        this.chunks = chunks;
        this.outbox = outbox;
        this.transaction = transaction;
        this.json = json;
    }

    public void handleParsedDocumentEvent(String payload) {
        ParsedDocumentEvent event = ParsedDocumentEvent.from(EventPayloads.read(json, payload));

        // 1. check
        Boolean ready = transaction.execute(status -> isWaitingForChunking(event));
        if (!Boolean.TRUE.equals(ready)) {
            return;
        }

        // 2. download
        ParsedDocumentFile parsed;
        try (InputStream in = storage.open(event.parsedObjectKey())) {
            parsed = json.readValue(in, ParsedDocumentFile.class);
        } catch (IOException e) {
            throw new UnparseableDocumentException("Could not read parsed file " + event.parsedObjectKey(), e);
        }

        // 3. chunk
        List<ChunkDraft> drafts = chunker.chunk(parsed);
        if (drafts.isEmpty()) {
            throw new UnparseableDocumentException("Parsed document " + event.documentVersionId() + " produced no chunks");
        }

        // 4. record
        transaction.executeWithoutResult(status -> save(event, drafts));
    }

    private boolean isWaitingForChunking(ParsedDocumentEvent event) {
        DocumentVersionEntity version = versions.findById(event.documentVersionId()).orElse(null);
        if (version == null) {
            log.warn("Skipping parsed event for unknown document version {}", event.documentVersionId());
            return false;
        }
        if (version.getStatus() != VersionStatus.PARSED) {
            log.info("Version {} is {}, not PARSED: skipping duplicate event", version.getId(), version.getStatus());
            return false;
        }
        return true;
    }

    private void save(ParsedDocumentEvent event, List<ChunkDraft> drafts) {
        DocumentVersionEntity version = versions.findById(event.documentVersionId())
                .orElseThrow(() -> new IllegalStateException("Version disappeared: " + event.documentVersionId()));
        if (version.getStatus() != VersionStatus.PARSED) {
            return;   // another instance finished first
        }

        UUID documentId = event.documentId();
        int versionNo = version.getVersionNo();
        Map<ChunkLevel, Integer> countByLevel = new EnumMap<>(ChunkLevel.class);
        for (ChunkDraft draft : drafts) {   // parents come before their children, so the FK is satisfied
            ChunkEntity chunk = new ChunkEntity(event.tenantId(), documentId, event.documentVersionId(), versionNo,
                    draft.level(), draft.ordinal(), draft.sectionPath(), draft.content(), draft.tokenCount(),
                    sha256(draft.content()));
            chunk.setPageNo(draft.pageNo());
            chunk.setMetadata(json.writeValueAsString(draft.metadata()));
            if (draft.parentOrdinal() != null) {
                chunk.setParentChunkId(ChunkEntity.deterministicId(documentId, versionNo, ChunkLevel.PARENT,
                        draft.parentOrdinal()));
            }
            chunks.save(chunk);
            countByLevel.merge(draft.level(), 1, Integer::sum);
        }
        int superseded = chunks.markOlderVersionsSuperseded(documentId, event.documentVersionId());
        version.markChunked(drafts.size());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("eventType", EventTypes.DOCUMENT_CHUNKED);
        payload.put("occurredAt", Instant.now().toString());
        payload.put("tenantId", event.tenantId().toString());
        payload.put("documentId", documentId.toString());
        payload.put("documentVersionId", event.documentVersionId().toString());
        payload.put("versionNo", versionNo);
        payload.put("ingestionJobId", event.ingestionJobId().toString());
        payload.put("chunkCount", drafts.size());
        payload.put("parentChunks", countByLevel.getOrDefault(ChunkLevel.PARENT, 0));
        payload.put("childChunks", countByLevel.getOrDefault(ChunkLevel.CHILD, 0));
        payload.put("summaryChunks", countByLevel.getOrDefault(ChunkLevel.SUMMARY, 0));
        outbox.save(new OutboxEventEntity(UploadDocumentService.AGGREGATE_TYPE, documentId,
                EventTypes.DOCUMENT_CHUNKED, json.writeValueAsString(payload)));

        log.info("Chunked version {} (v{}): {} chunks {}, {} older chunk(s) superseded",
                event.documentVersionId(), versionNo, drafts.size(), countByLevel, superseded);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime ships SHA-256", e);
        }
    }
}
