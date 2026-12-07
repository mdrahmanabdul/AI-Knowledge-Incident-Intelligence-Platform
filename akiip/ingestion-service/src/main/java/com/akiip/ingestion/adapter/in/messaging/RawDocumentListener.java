package com.akiip.ingestion.adapter.in.messaging;

import com.akiip.ingestion.application.ParseDocumentService;
import com.akiip.ingestion.application.events.EventTypes;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Kafka entry point of the parse worker. All consumers in group "akiip-parser" share the topic's
 * partitions, so running more instances of this service parses more documents in parallel.
 * Errors are handled by {@link KafkaErrorHandlingConfiguration} (retry, then DLQ).
 *
 * Disable with {@code akiip.parser.enabled=false} (some tests do).
 */
@Component
public class RawDocumentListener {

    private final ParseDocumentService parseDocument;

    public RawDocumentListener(ParseDocumentService parseDocument) {
        this.parseDocument = parseDocument;
    }

    @KafkaListener(id = "raw-document-parser", groupId = "akiip-parser", topics = EventTypes.DOCUMENT_RAW,
            autoStartup = "${akiip.parser.enabled:true}")
    public void onRawDocument(String payload) {
        parseDocument.handleRawDocumentEvent(payload);
    }
}
