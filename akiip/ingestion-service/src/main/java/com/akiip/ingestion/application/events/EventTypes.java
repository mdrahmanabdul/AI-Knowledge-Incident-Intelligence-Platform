package com.akiip.ingestion.application.events;

/**
 * Event names. The outbox relay publishes each outbox row to the Kafka topic with the same
 * name as its event_type, so these are also topic names. "v1" = version of the payload format:
 * an incompatible change gets a new topic (v2) instead of breaking existing consumers.
 */
public final class EventTypes {

    /** Upload accepted, raw file is in object storage. Consumed by the parse worker. */
    public static final String DOCUMENT_RAW = "document.raw.v1";

    /** Text extracted into heading sections (parsed JSON in object storage). Consumed by the chunk worker. */
    public static final String DOCUMENT_PARSED = "document.parsed.v1";

    /** Chunks saved for a version. Consumed by the embedding worker. */
    public static final String DOCUMENT_CHUNKED = "document.chunked.v1";

    /** Every searchable chunk of a version has a vector: the document is searchable. */
    public static final String DOCUMENT_INDEXED = "document.indexed.v1";

    /** A document was deleted and hidden from search (Day 9). Consumed by the purge worker. */
    public static final String DOCUMENT_DELETED = "document.deleted.v1";

    /** Dead-letter queue: raw events that still failed after all retries. Needs a human look. */
    public static final String DOCUMENT_RAW_DLQ = "document.raw.v1.dlq";

    /** Dead-letter queue for parsed events the chunk worker could not handle. */
    public static final String DOCUMENT_PARSED_DLQ = "document.parsed.v1.dlq";

    /** Dead-letter queue for chunked events the embedding worker could not handle. */
    public static final String DOCUMENT_CHUNKED_DLQ = "document.chunked.v1.dlq";

    /** Dead-letter queue for delete events the purge worker could not finish. */
    public static final String DOCUMENT_DELETED_DLQ = "document.deleted.v1.dlq";

    private EventTypes() {
    }
}
