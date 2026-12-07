package com.akiip.ingestion.application;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.commons.redaction.PiiType;
import com.akiip.commons.redaction.RedactionResult;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobRepository;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventEntity;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventRepository;
import com.akiip.ingestion.application.events.EventTypes;
import com.akiip.ingestion.application.events.EventPayloads;
import com.akiip.ingestion.application.events.RawDocumentEvent;
import com.akiip.ingestion.application.parsing.ParsedDocument;
import com.akiip.ingestion.application.parsing.ParsedDocumentFile;
import com.akiip.ingestion.application.parsing.ParsedSection;
import com.akiip.ingestion.application.parsing.UnparseableDocumentException;
import com.akiip.ingestion.application.port.out.DocumentParserPort;
import com.akiip.ingestion.application.port.out.ObjectStoragePort;
import com.akiip.ingestion.domain.JobStatus;
import com.akiip.ingestion.domain.VersionStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Day 6 parse worker: handles one {@code document.raw.v1} event.
 *
 * <pre>
 * 1. start     version must still be RECEIVED (else: already done -> skip); job QUEUED -> RUNNING
 * 2. download  raw file from object storage
 * 3. parse     PDF / DOCX / Markdown / HTML / text -> heading sections, then redact PII and secrets
 * 4. store     parsed JSON -> tenants/{tenant}/parsed/{versionId}.json
 * 5. record    ONE transaction: version -> PARSED + outbox row document.parsed.v1 (for chunking, Day 7)
 * </pre>
 *
 * Any exception propagates to the Kafka error handler, which retries 3 times and then moves the
 * message to the dead-letter queue and marks the job FAILED ({@link PipelineFailureService}).
 * Safe to run twice for the same event (at-least-once delivery): step 1 skips finished versions,
 * and steps 4-5 overwrite/repeat with identical results.
 */
@Service
public class ParseDocumentService {

    static final int PARSED_FORMAT_VERSION = 1;

    private static final Logger log = LoggerFactory.getLogger(ParseDocumentService.class);

    private final ObjectStoragePort storage;
    private final DocumentParserPort parser;
    private final DocumentVersionRepository versions;
    private final IngestionJobRepository jobs;
    private final OutboxEventRepository outbox;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final PiiRedactor redactor;

    public ParseDocumentService(ObjectStoragePort storage, DocumentParserPort parser,
                                DocumentVersionRepository versions, IngestionJobRepository jobs,
                                OutboxEventRepository outbox, TransactionTemplate transaction, JsonMapper json,
                                PiiRedactor redactor) {
        this.storage = storage;
        this.parser = parser;
        this.versions = versions;
        this.jobs = jobs;
        this.outbox = outbox;
        this.transaction = transaction;
        this.json = json;
        this.redactor = redactor;
    }

    public void handleRawDocumentEvent(String payload) {
        RawDocumentEvent event = RawDocumentEvent.from(EventPayloads.read(json, payload));

        // 1. start
        Boolean shouldParse = transaction.execute(status -> start(event));
        if (!Boolean.TRUE.equals(shouldParse)) {
            return;
        }

        // 2 + 3. download and parse
        ParsedDocument parsed;
        try (InputStream raw = storage.open(event.rawObjectKey())) {
            parsed = parser.parse(event.mimeType(), raw);
        } catch (IOException e) {
            throw new UnparseableDocumentException(
                    "Could not parse '" + event.fileName() + "' as " + event.mimeType() + ": " + e.getMessage(), e);
        }
        if (parsed.sections().isEmpty()) {
            throw new UnparseableDocumentException("No text found in '" + event.fileName()
                    + "' (scanned images without text need OCR, which is not supported yet)");
        }

        // 3b. redact personal data and secrets. Nothing after this point (parsed JSON, chunks,
        //     embeddings, LLM prompts, search results) ever sees them. Only the raw file keeps them.
        Map<PiiType, Integer> redactionTotals = new EnumMap<>(PiiType.class);
        parsed = redact(parsed, redactionTotals);
        Map<String, Integer> redactions = new RedactionResult("", redactionTotals).countsByName();
        ParsedDocument clean = parsed;

        // 4. store parsed JSON
        String parsedKey = "tenants/" + event.tenantId() + "/parsed/" + event.documentVersionId() + ".json";
        byte[] body = json.writeValueAsBytes(new ParsedDocumentFile(PARSED_FORMAT_VERSION,
                event.tenantId(), event.documentId(), event.documentVersionId(), event.title(),
                event.fileName(), event.mimeType(), parsed.parser(), parsed.pageCount(),
                Instant.now(), parsed.sections(), redactions));
        storage.put(parsedKey, () -> new ByteArrayInputStream(body), body.length, "application/json");

        // 5. record
        transaction.executeWithoutResult(status -> finish(event, parsedKey, clean, redactions));
        log.info("Parsed '{}' (version {}): {} sections, {} characters, redacted {}",
                event.fileName(), event.documentVersionId(), clean.sections().size(), clean.totalCharacters(),
                redactions.isEmpty() ? "nothing" : redactions);
    }

    private boolean start(RawDocumentEvent event) {
        DocumentVersionEntity version = versions.findById(event.documentVersionId()).orElse(null);
        if (version == null) {
            log.warn("Skipping event for unknown document version {}", event.documentVersionId());
            return false;
        }
        if (version.getStatus() != VersionStatus.RECEIVED) {
            log.info("Version {} is already {}, skipping duplicate event", version.getId(), version.getStatus());
            return false;
        }
        jobs.findById(event.ingestionJobId())
                .filter(job -> job.getStatus() == JobStatus.QUEUED)
                .ifPresent(job -> job.start());   // QUEUED -> RUNNING, saved on commit
        return true;
    }

    /** Same sections with personal data and secrets replaced by placeholders; totals counted per type. */
    private ParsedDocument redact(ParsedDocument parsed, Map<PiiType, Integer> totals) {
        List<ParsedSection> sections = new ArrayList<>();
        for (ParsedSection section : parsed.sections()) {
            RedactionResult text = redactor.redact(section.text());
            text.counts().forEach((type, count) -> totals.merge(type, count, Integer::sum));
            List<String> headingPath = new ArrayList<>();
            for (String heading : section.headingPath()) {
                headingPath.add(redactor.redact(heading).text());   // headings repeat per section: not counted
            }
            sections.add(new ParsedSection(section.ordinal(), headingPath, section.level(), section.pageNo(),
                    text.text()));
        }
        return new ParsedDocument(parsed.parser(), parsed.pageCount(), sections);
    }

    private void finish(RawDocumentEvent event, String parsedKey, ParsedDocument parsed,
                        Map<String, Integer> redactions) {
        DocumentVersionEntity version = versions.findById(event.documentVersionId())
                .orElseThrow(() -> new IllegalStateException("Version disappeared: " + event.documentVersionId()));
        version.markParsed(parsedKey);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("eventType", EventTypes.DOCUMENT_PARSED);
        payload.put("occurredAt", Instant.now().toString());
        payload.put("tenantId", event.tenantId().toString());
        payload.put("documentId", event.documentId().toString());
        payload.put("documentVersionId", event.documentVersionId().toString());
        payload.put("ingestionJobId", event.ingestionJobId().toString());
        payload.put("title", event.title());
        payload.put("mimeType", event.mimeType());
        payload.put("parser", parsed.parser());
        payload.put("pageCount", parsed.pageCount());
        payload.put("sectionCount", parsed.sections().size());
        payload.put("redactions", redactions);
        payload.put("parsedObjectKey", parsedKey);
        payload.put("parsedObjectUri", storage.uriFor(parsedKey));
        outbox.save(new OutboxEventEntity(UploadDocumentService.AGGREGATE_TYPE, event.documentId(),
                EventTypes.DOCUMENT_PARSED, json.writeValueAsString(payload)));
    }

}
