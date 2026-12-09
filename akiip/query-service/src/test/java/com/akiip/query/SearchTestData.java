package com.akiip.query;

import com.akiip.commons.redaction.PiiRedactor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

/**
 * A small knowledge base for search tests, in its own fresh tenant (so test classes sharing the database
 * do not see each other's rows). Chunks are inserted the way ingestion-service stores them: CHILD chunks
 * with a vector of "section path + text", PARENT chunks without one.
 *
 * <p>Besides the visible documents it inserts chunks that search must NEVER return, all containing the
 * words the tests search for: a superseded version, a deleted document, another tenant's document and a
 * PARENT chunk. If a filter breaks, they show up.
 */
public final class SearchTestData {

    public static final String PAYMENT_VPA = "rahul.k@okaxis";   // fake data

    public final UUID tenantId = UUID.randomUUID();
    public final UUID otherTenantId = UUID.randomUUID();

    public UUID upiSymptomsChunk;      // RUNBOOK, mentions ERR-1042 and U30
    public UUID upiMitigationChunk;    // RUNBOOK
    public UUID upiParentChunk;        // PARENT of the two above
    public UUID kafkaChunk;            // RUNBOOK about consumer lag
    public UUID refundChunk;           // POSTMORTEM about refunds paid twice
    public UUID escalationChunk;       // CHAT_THREAD containing a redacted UPI id
    public UUID upiRunbookDocument;
    public List<UUID> hiddenChunks;

    private final JdbcTemplate jdbc;
    private final UUID sourceId = UUID.randomUUID();
    private final UUID otherSourceId = UUID.randomUUID();

    private SearchTestData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static SearchTestData insert(JdbcTemplate jdbc, PiiRedactor redactor) {
        SearchTestData data = new SearchTestData(jdbc);
        data.insertAll(redactor);
        return data;
    }

    private void insertAll(PiiRedactor redactor) {
        tenant(tenantId, sourceId);
        tenant(otherTenantId, otherSourceId);

        // --- visible ------------------------------------------------------------------------------
        upiRunbookDocument = document(tenantId, sourceId, "UPI Switch Timeout Runbook", "RUNBOOK", "ACTIVE");
        UUID upiVersion = version(upiRunbookDocument, 1);
        upiParentChunk = chunk(tenantId, upiRunbookDocument, upiVersion, null, 0, "PARENT", "UPI Switch Timeout Runbook",
                "Parent section of the UPI switch timeout runbook. ERR-1042 and U30 appear in the children.", "{}", true);
        upiSymptomsChunk = chunk(tenantId, upiRunbookDocument, upiVersion, upiParentChunk, 0, "CHILD",
                "UPI Switch Timeout Runbook > Symptoms",
                "Customers see payment pending. The gateway returns HTTP 504 and logs ERR-1042. "
                        + "Issuer responses arrive with response code U30 after the 30 second deadline.",
                "{\"errorCodes\": [\"ERR-1042\", \"U30\"], \"httpStatuses\": [\"504\"]}", true);
        upiMitigationChunk = chunk(tenantId, upiRunbookDocument, upiVersion, upiParentChunk, 1, "CHILD",
                "UPI Switch Timeout Runbook > Mitigation",
                "Restart the upi-switch-adapter pods one at a time. Raise the issuer timeout only after "
                        + "checking bank health on the switch dashboard.", "{}", true);

        UUID kafkaDocument = document(tenantId, sourceId, "Kafka Consumer Lag Runbook", "RUNBOOK", "ACTIVE");
        kafkaChunk = chunk(tenantId, kafkaDocument, version(kafkaDocument, 1), null, 0, "CHILD",
                "Kafka Consumer Lag Runbook > Diagnosis",
                "When the consumer group ledger-writer falls behind on topic payments.events, look for "
                        + "rebalance storms and slow database writes.", "{}", true);

        UUID refundDocument = document(tenantId, sourceId, "Duplicate Refunds Postmortem", "POSTMORTEM", "ACTIVE");
        refundChunk = chunk(tenantId, refundDocument, version(refundDocument, 1), null, 0, "CHILD",
                "Duplicate Refunds Postmortem > Summary",
                "A merchant client retried refund requests after a timeout, so 212 refunds were paid twice. "
                        + "Idempotency keys now stop duplicate refunds.", "{}", true);

        // stored the way ingestion stores it: the UPI id replaced by its <VPA:xxxxxxxx> placeholder
        UUID chatDocument = document(tenantId, sourceId, "Customer escalation", "CHAT_THREAD", "ACTIVE");
        escalationChunk = chunk(tenantId, chatDocument, version(chatDocument, 1), null, 0, "CHILD", "Escalation",
                redactor.redact("Escalation from customer " + PAYMENT_VPA
                        + " about failed collect requests on Monday.").text(), "{}", true);

        // --- must never be returned -------------------------------------------------------------
        String bait = "ERR-1042 U30 refunds paid twice ledger-writer consumer group escalation collect requests";
        UUID oldDocument = document(tenantId, sourceId, "Old Kafka Runbook", "RUNBOOK", "ACTIVE");
        UUID superseded = chunk(tenantId, oldDocument, version(oldDocument, 1), null, 0, "CHILD", "Old version",
                "Superseded text. " + bait, "{\"errorCodes\": [\"ERR-1042\"]}", false);
        version(oldDocument, 2);

        UUID deletedDocument = document(tenantId, sourceId, "Deleted Runbook", "RUNBOOK", "DELETED");
        UUID deleted = chunk(tenantId, deletedDocument, version(deletedDocument, 1), null, 0, "CHILD", "Deleted",
                "Deleted document. " + bait, "{\"errorCodes\": [\"ERR-1042\"]}", true);

        UUID foreignDocument = document(otherTenantId, otherSourceId, "Other tenant runbook", "RUNBOOK", "ACTIVE");
        UUID foreign = chunk(otherTenantId, foreignDocument, version(foreignDocument, 1), null, 0, "CHILD",
                "Other tenant", "Another tenant's text. " + bait, "{\"errorCodes\": [\"ERR-1042\"]}", true);

        hiddenChunks = List.of(superseded, deleted, foreign, upiParentChunk);
    }

    private void tenant(UUID id, UUID source) {
        jdbc.update("INSERT INTO tenant (id, name, slug) VALUES (?, ?, ?)", id, "Test " + id, "test-" + id);
        jdbc.update("INSERT INTO source_connector (id, tenant_id, type, name) VALUES (?, ?, 'UPLOAD', 'uploads')",
                source, id);
    }

    private UUID document(UUID tenant, UUID source, String title, String docType, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO document (id, tenant_id, source_id, external_id, title, doc_type, status)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, tenant, source, title + ".md", title, docType, status);
        return id;
    }

    private UUID version(UUID document, int versionNo) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO document_version (id, document_id, version_no, content_hash, raw_object_key, status)
                VALUES (?, ?, ?, ?, ?, 'INDEXED')
                """, id, document, versionNo, "hash-" + id, "raw/" + id);
        return id;
    }

    private UUID chunk(UUID tenant, UUID document, UUID version, UUID parent, int ordinal, String level,
                       String sectionPath, String content, String metadataJson, boolean latest) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO chunk (id, tenant_id, document_id, document_version_id, parent_chunk_id, ordinal,
                                   chunk_level, section_path, content, token_count, content_hash, metadata, is_latest)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 50, ?, CAST(? AS jsonb), ?)
                """, id, tenant, document, version, parent, ordinal, level, sectionPath, content, "hash-" + id,
                metadataJson, latest);
        if (!"PARENT".equals(level)) {
            jdbc.update("INSERT INTO chunk_embedding (chunk_id, embedding, model) VALUES (?, CAST(? AS vector), 'fake')",
                    id, FakeEmbeddings.literal(sectionPath + "\n\n" + content));
        }
        return id;
    }
}
