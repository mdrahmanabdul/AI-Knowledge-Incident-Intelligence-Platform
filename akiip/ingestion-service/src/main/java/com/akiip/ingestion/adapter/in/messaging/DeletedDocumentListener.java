package com.akiip.ingestion.adapter.in.messaging;

import com.akiip.ingestion.application.DocumentPurgeService;
import com.akiip.ingestion.application.events.EventTypes;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Kafka entry point of the purge worker (consumer group "akiip-purger").
 * Errors: retried, then {@code document.deleted.v1.dlq}. Disable with {@code akiip.purger.enabled=false}.
 */
@Component
public class DeletedDocumentListener {

    private final DocumentPurgeService purge;

    public DeletedDocumentListener(DocumentPurgeService purge) {
        this.purge = purge;
    }

    @KafkaListener(id = "deleted-document-purger", groupId = "akiip-purger", topics = EventTypes.DOCUMENT_DELETED,
            autoStartup = "${akiip.purger.enabled:true}")
    public void onDeletedDocument(String payload) {
        purge.handleDeletedDocumentEvent(payload);
    }
}
