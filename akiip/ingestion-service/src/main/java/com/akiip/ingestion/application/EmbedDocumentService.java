package com.akiip.ingestion.application;

import com.akiip.ingestion.adapter.out.persistence.ChunkEntity;
import com.akiip.ingestion.adapter.out.persistence.ChunkRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.EmbeddingStore;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobRepository;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventEntity;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventRepository;
import com.akiip.ingestion.application.events.ChunkedDocumentEvent;
import com.akiip.ingestion.application.events.EventPayloads;
import com.akiip.ingestion.application.events.EventTypes;
import com.akiip.ingestion.application.port.out.EmbeddingPort;
import com.akiip.ingestion.domain.ChunkLevel;
import com.akiip.ingestion.domain.VersionStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Day 8 embedding worker: handles one {@code document.chunked.v1} event.
 *
 * <pre>
 * 1. check     version must be CHUNKED (INDEXED = duplicate event -> skip)
 * 2. collect   the searchable chunks (CHILD + SUMMARY; PARENTs are only read, never searched)
 *    context   Day 27 (optional): an LLM-written sentence situating each CHILD in its document
 * 3. cache     text = "section path + content"; key = SHA-256(text) + model.
 *              Unchanged chunks of a new version hit the cache and are NOT sent to the model.
 * 4. embed     only the misses, in batches (one Ollama call per batch); cache the new vectors
 * 5. record    ONE transaction: chunk_embedding rows, version INDEXED, job SUCCEEDED,
 *              outbox row document.indexed.v1
 * </pre>
 */
@Service
public class EmbedDocumentService {

    private static final Logger log = LoggerFactory.getLogger(EmbedDocumentService.class);

    private final EmbeddingPort embeddings;
    private final EmbeddingStore store;
    private final ChunkRepository chunks;
    private final DocumentVersionRepository versions;
    private final IngestionJobRepository jobs;
    private final OutboxEventRepository outbox;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final int batchSize;
    private final com.akiip.ingestion.application.contextual.ChunkContextualizer contextualizer;

    public EmbedDocumentService(EmbeddingPort embeddings, EmbeddingStore store, ChunkRepository chunks,
                                DocumentVersionRepository versions, IngestionJobRepository jobs,
                                OutboxEventRepository outbox, TransactionTemplate transaction, JsonMapper json,
                                @Value("${akiip.embedding.batch-size:32}") int batchSize,
                                com.akiip.ingestion.application.contextual.ChunkContextualizer contextualizer) {
        this.contextualizer = contextualizer;
        this.embeddings = embeddings;
        this.store = store;
        this.chunks = chunks;
        this.versions = versions;
        this.jobs = jobs;
        this.outbox = outbox;
        this.transaction = transaction;
        this.json = json;
        this.batchSize = batchSize;
    }

    public void handleChunkedDocumentEvent(String payload) {
        ChunkedDocumentEvent event = ChunkedDocumentEvent.from(EventPayloads.read(json, payload));
        String model = embeddings.modelName();

        // 1 + 2. check and collect
        List<ChunkEntity> searchable = transaction.execute(status -> searchableChunks(event));
        if (searchable == null) {
            return;
        }
        // 2b. Day 27: contextual retrieval (off unless akiip.contextual.enabled=true)
        if (contextualizer.enabled()) {
            contextualizer.addContext(searchable);
        }

        // 3. look up the cache: text hash -> vector
        Map<UUID, String> hashByChunk = new LinkedHashMap<>();
        Map<String, String> textByHash = new LinkedHashMap<>();
        for (ChunkEntity chunk : searchable) {
            String text = embeddingText(chunk);
            String hash = sha256(text);
            hashByChunk.put(chunk.getId(), hash);
            textByHash.putIfAbsent(hash, text);
        }
        Map<String, float[]> vectorByHash = new LinkedHashMap<>(store.findCached(model, textByHash.keySet()));
        int cacheHits = vectorByHash.size();

        // 4. embed only what the cache doesn't have, batch by batch
        List<String> missing = new ArrayList<>();
        for (String hash : textByHash.keySet()) {
            if (!vectorByHash.containsKey(hash)) {
                missing.add(hash);
            }
        }
        for (int start = 0; start < missing.size(); start += batchSize) {
            List<String> batchHashes = missing.subList(start, Math.min(missing.size(), start + batchSize));
            List<String> texts = batchHashes.stream().map(textByHash::get).toList();
            List<float[]> vectors = embeddings.embedDocuments(texts);
            Map<String, float[]> fresh = new LinkedHashMap<>();
            for (int i = 0; i < batchHashes.size(); i++) {
                fresh.put(batchHashes.get(i), vectors.get(i));
            }
            store.cache(model, fresh);   // committed right away: a retry after a crash reuses this work
            vectorByHash.putAll(fresh);
        }

        // 5. record
        Map<UUID, float[]> vectorByChunk = new LinkedHashMap<>();
        hashByChunk.forEach((chunkId, hash) -> vectorByChunk.put(chunkId, vectorByHash.get(hash)));
        int embedded = missing.size();
        transaction.executeWithoutResult(status -> finish(event, model, vectorByChunk, cacheHits, embedded));
    }

    /** The chunks to embed, or null when this version is not waiting for embeddings. */
    private List<ChunkEntity> searchableChunks(ChunkedDocumentEvent event) {
        DocumentVersionEntity version = versions.findById(event.documentVersionId()).orElse(null);
        if (version == null) {
            log.warn("Skipping chunked event for unknown document version {}", event.documentVersionId());
            return null;
        }
        if (version.getStatus() != VersionStatus.CHUNKED) {
            log.info("Version {} is {}, not CHUNKED: skipping duplicate event", version.getId(), version.getStatus());
            return null;
        }
        return chunks.findByDocumentVersionIdOrderByOrdinalAsc(event.documentVersionId()).stream()
                .filter(chunk -> chunk.getChunkLevel() != ChunkLevel.PARENT)
                .toList();
    }

    private void finish(ChunkedDocumentEvent event, String model, Map<UUID, float[]> vectorByChunk,
                        int cacheHits, int embedded) {
        DocumentVersionEntity version = versions.findById(event.documentVersionId())
                .orElseThrow(() -> new IllegalStateException("Version disappeared: " + event.documentVersionId()));
        if (version.getStatus() != VersionStatus.CHUNKED) {
            return;   // another instance finished first
        }
        store.saveChunkEmbeddings(model, vectorByChunk);
        version.markIndexed(model, version.getChunkCount() == null ? 0 : version.getChunkCount());
        jobs.findById(event.ingestionJobId()).ifPresent(job -> job.succeed(1, 1, vectorByChunk.size()));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("eventType", EventTypes.DOCUMENT_INDEXED);
        payload.put("occurredAt", Instant.now().toString());
        payload.put("tenantId", event.tenantId().toString());
        payload.put("documentId", event.documentId().toString());
        payload.put("documentVersionId", event.documentVersionId().toString());
        payload.put("ingestionJobId", event.ingestionJobId().toString());
        payload.put("embeddingModel", model);
        payload.put("indexedChunks", vectorByChunk.size());
        payload.put("newlyEmbedded", embedded);
        payload.put("cacheHits", cacheHits);
        outbox.save(new OutboxEventEntity(UploadDocumentService.AGGREGATE_TYPE, event.documentId(),
                EventTypes.DOCUMENT_INDEXED, json.writeValueAsString(payload)));

        log.info("Indexed version {}: {} chunk vectors ({} newly embedded with {}, {} from cache)",
                event.documentVersionId(), vectorByChunk.size(), embedded, model, cacheHits);
    }

    /**
     * What the model sees for a chunk: its heading path, then its text. The path adds context a
     * 300-token chunk lacks on its own ("Step 2" means little; "UPI Runbook > Diagnosis > Step 2" does).
     * Day 27: with contextual retrieval, the LLM-written context sentence comes first.
     */
    static String embeddingText(ChunkEntity chunk) {
        String text = chunk.getSectionPath() == null
                ? chunk.getContent()
                : chunk.getSectionPath() + "\n\n" + chunk.getContent();
        return chunk.getContextPrefix() == null || chunk.getContextPrefix().isBlank()
                ? text
                : chunk.getContextPrefix() + "\n\n" + text;
    }

    /** Also used by the purge to find this document's embedding_cache rows. */
    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime ships SHA-256", e);
        }
    }
}
