package com.akiip.ingestion.adapter.in.messaging;

import com.akiip.ingestion.application.ChunkDocumentService;
import com.akiip.ingestion.application.events.EventTypes;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Kafka entry point of the chunk worker (consumer group "akiip-chunker").
 * Errors: retried, then {@code document.parsed.v1.dlq} ({@link KafkaErrorHandlingConfiguration}).
 * Disable with {@code akiip.chunker.enabled=false}.
 */
@Component
public class ParsedDocumentListener {

    private final ChunkDocumentService chunkDocument;

    public ParsedDocumentListener(ChunkDocumentService chunkDocument) {
        this.chunkDocument = chunkDocument;
    }

    @KafkaListener(id = "parsed-document-chunker", groupId = "akiip-chunker", topics = EventTypes.DOCUMENT_PARSED,
            autoStartup = "${akiip.chunker.enabled:true}")
    public void onParsedDocument(String payload) {
        chunkDocument.handleParsedDocumentEvent(payload);
    }
}
