package com.akiip.ingestion.adapter.in.messaging;

import com.akiip.ingestion.application.EmbedDocumentService;
import com.akiip.ingestion.application.events.EventTypes;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Kafka entry point of the embedding worker (consumer group "akiip-embedder").
 * Errors: retried, then {@code document.chunked.v1.dlq} ({@link KafkaErrorHandlingConfiguration}).
 * Disable with {@code akiip.embedder.enabled=false}.
 */
@Component
public class ChunkedDocumentListener {

    private final EmbedDocumentService embedDocument;

    public ChunkedDocumentListener(EmbedDocumentService embedDocument) {
        this.embedDocument = embedDocument;
    }

    @KafkaListener(id = "chunked-document-embedder", groupId = "akiip-embedder", topics = EventTypes.DOCUMENT_CHUNKED,
            autoStartup = "${akiip.embedder.enabled:true}")
    public void onChunkedDocument(String payload) {
        embedDocument.handleChunkedDocumentEvent(payload);
    }
}
