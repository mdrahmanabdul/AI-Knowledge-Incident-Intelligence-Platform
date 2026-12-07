package com.akiip.ingestion;

import com.akiip.commons.security.KeycloakGroupsAuthoritiesConverter;
import com.akiip.ingestion.adapter.out.persistence.ChunkEmbeddingRepository;
import com.akiip.ingestion.application.events.EventTypes;
import com.jayway.jsonpath.JsonPath;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.redpanda.RedpandaContainer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Days 6-8 "done when", end to end with real Postgres, RustFS and Redpanda in Docker
 * (the embedding model is a fake, see {@link FakeEmbeddingTestConfig}):
 * <ol>
 *   <li>an uploaded PDF is relayed to Kafka, parsed (parsed JSON in object storage), chunked into
 *       parent/child rows, and its child chunks are embedded: version INDEXED, job SUCCEEDED</li>
 *   <li>a new version re-embeds only the chunks whose text changed (embedding cache)</li>
 *   <li>a broken file is retried, then lands in the dead-letter queue and its job is FAILED</li>
 *   <li>Day 9: personal data and secrets never reach chunks or the model; DELETE hides a document from
 *       search at once and the purge then removes its chunks, vectors and files</li>
 * </ol>
 * Relay and retries run fast here (200 ms) so the test doesn't wait long.
 */
@SpringBootTest(properties = {
        "akiip.outbox.relay.interval-ms=200",
        "akiip.pipeline.retry-interval-ms=200"
})
@Import({PostgresTestContainerConfig.class, ObjectStoreTestContainerConfig.class, RedpandaTestContainerConfig.class,
        FakeEmbeddingTestConfig.class})
class IngestionPipelineTest {

    private static final String DEV_TENANT = "00000000-0000-0000-0000-000000000001";
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired S3Client s3;
    @Autowired RedpandaContainer redpanda;
    @Autowired FakeEmbeddingTestConfig.RecordingEmbeddingPort fakeEmbeddings;
    @Autowired ChunkEmbeddingRepository chunkEmbeddings;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void uploadedPdf_isRelayedParsedChunkedAndIndexed() throws Exception {
        String versionId = upload("runbook-" + UUID.randomUUID() + ".pdf",
                TestDocuments.runbookPdf(UUID.randomUUID().toString()), "RUNBOOK");

        // outbox -> Kafka -> parse -> outbox -> Kafka -> chunk -> outbox -> Kafka -> embed -> INDEXED
        await().atMost(TIMEOUT).untilAsserted(() ->
                assertThat(versionStatus(versionId)).isEqualTo("INDEXED"));

        // the raw event was published by the relay
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outbox o JOIN document_version v ON v.document_id = o.aggregate_id
                WHERE v.id = ?::uuid AND o.event_type = 'document.raw.v1' AND o.published_at IS NOT NULL
                """, Integer.class, versionId)).isEqualTo(1);

        // parsed JSON is in object storage, with the PDF's two bookmark sections and page numbers
        String parsedKey = jdbc.queryForObject(
                "SELECT parsed_object_key FROM document_version WHERE id = ?::uuid", String.class, versionId);
        assertThat(parsedKey).isEqualTo("tenants/" + DEV_TENANT + "/parsed/" + versionId + ".json");
        String parsedJson = new String(s3.getObjectAsBytes(r -> r.bucket("akiip-raw-test").key(parsedKey))
                .asByteArray(), StandardCharsets.UTF_8);
        assertThat((String) JsonPath.read(parsedJson, "$.documentVersionId")).isEqualTo(versionId);
        assertThat((String) JsonPath.read(parsedJson, "$.parser")).isEqualTo("pdfbox");
        assertThat((Integer) JsonPath.read(parsedJson, "$.pageCount")).isEqualTo(2);
        assertThat((List<?>) JsonPath.read(parsedJson, "$.sections")).hasSize(2);
        assertThat((String) JsonPath.read(parsedJson, "$.sections[1].headingPath[0]")).isEqualTo("Resolution");
        assertThat((Integer) JsonPath.read(parsedJson, "$.sections[1].pageNo")).isEqualTo(2);

        // chunks: one PARENT per PDF section, each with a CHILD pointing at it
        List<Map<String, Object>> chunks = jdbc.queryForList("""
                SELECT chunk_level, ordinal, section_path, page_no, parent_chunk_id::text AS parent, is_latest,
                       content, length(content_hash) AS hash_length
                FROM chunk WHERE document_version_id = ?::uuid ORDER BY chunk_level DESC, ordinal
                """, versionId);
        assertThat(chunks).extracting(c -> c.get("chunk_level"))
                .containsExactly("PARENT", "PARENT", "CHILD", "CHILD");
        assertThat(chunks).extracting(c -> c.get("section_path"))
                .containsExactly("Introduction", "Resolution", "Introduction", "Resolution");
        assertThat(chunks).extracting(c -> ((Number) c.get("page_no")).intValue()).containsExactly(1, 2, 1, 2);
        assertThat(chunks.get(2).get("parent")).isNotNull();
        assertThat(chunks).allSatisfy(c -> {
            assertThat(c.get("is_latest")).isEqualTo(true);
            assertThat(((Number) c.get("hash_length")).intValue()).isEqualTo(64);
        });
        assertThat((String) chunks.get(3).get("content")).contains("Restart the switch adapter");
        assertThat(jdbc.queryForObject("SELECT chunk_count FROM document_version WHERE id = ?::uuid",
                Integer.class, versionId)).isEqualTo(4);

        // the two CHILD chunks have vectors (PARENTs are never searched, so never embedded)
        Map<String, Object> embedded = jdbc.queryForMap("""
                SELECT count(*) AS vectors, min(ce.model) AS model, min(vector_dims(ce.embedding)) AS dims
                FROM chunk_embedding ce JOIN chunk c ON c.id = ce.chunk_id
                WHERE c.document_version_id = ?::uuid AND c.chunk_level = 'CHILD'
                """, versionId);
        assertThat(((Number) embedded.get("vectors")).intValue()).isEqualTo(2);
        assertThat(embedded.get("model")).isEqualTo(FakeEmbeddingTestConfig.MODEL);
        assertThat(((Number) embedded.get("dims")).intValue()).isEqualTo(768);
        assertThat(jdbc.queryForObject("""
                SELECT embedding_model FROM document_version WHERE id = ?::uuid
                """, String.class, versionId)).isEqualTo(FakeEmbeddingTestConfig.MODEL);

        // the whole job is done, and the final event is in the outbox
        assertThat(jobStatus(versionId)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject(
                "SELECT chunks_indexed FROM ingestion_job WHERE document_version_id = ?::uuid",
                Integer.class, versionId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outbox o JOIN document_version v ON v.document_id = o.aggregate_id
                WHERE v.id = ?::uuid AND o.event_type = 'document.indexed.v1'
                """, Integer.class, versionId)).isEqualTo(1);
    }

    @Test
    void newVersion_reEmbedsOnlyTheChunksThatChanged() throws Exception {
        String name = "settlement-runbook-" + UUID.randomUUID() + ".md";
        String marker = UUID.randomUUID().toString();
        String unchanged = "# Cutoff\nThe RuPay settlement batch closes at 23:00 IST. Ref " + marker + "\n";
        String v1 = unchanged + "# Retries\nRetry a failed batch twice, then page the settlement on-call.\n";
        String v2 = unchanged + "# Retries\nRetry a failed batch three times, then page the settlement on-call.\n";

        String v1Id = upload(name, v1.getBytes(StandardCharsets.UTF_8), "RUNBOOK");
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(versionStatus(v1Id)).isEqualTo("INDEXED"));
        int embeddedBefore = fakeEmbeddings.embeddedTexts().size();

        String v2Id = upload(name, v2.getBytes(StandardCharsets.UTF_8), "RUNBOOK");
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(versionStatus(v2Id)).isEqualTo("INDEXED"));

        // v2 has 2 child chunks, but only the changed "Retries" one went to the model
        List<String> newlyEmbedded = fakeEmbeddings.embeddedTexts()
                .subList(embeddedBefore, fakeEmbeddings.embeddedTexts().size());
        assertThat(newlyEmbedded).hasSize(1);
        assertThat(newlyEmbedded.getFirst()).startsWith("Retries").contains("three times");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM chunk_embedding ce JOIN chunk c ON c.id = ce.chunk_id
                WHERE c.document_version_id = ?::uuid
                """, Integer.class, v2Id)).isEqualTo(2);

        // v1's chunks are no longer "latest", so search will only see v2
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM chunk WHERE document_version_id = ?::uuid AND is_latest",
                Integer.class, v1Id)).isZero();
    }

    @Test
    void brokenFile_isRetried_thenLandsInDeadLetterQueue_andJobFails() throws Exception {
        String versionId = upload("broken-" + UUID.randomUUID() + ".pdf",
                ("this is not a pdf " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8), "OTHER");

        await().atMost(TIMEOUT).untilAsserted(() ->
                assertThat(jobStatus(versionId)).isEqualTo("FAILED"));

        assertThat(versionStatus(versionId)).isEqualTo("FAILED");
        Map<String, Object> job = jdbc.queryForMap("""
                SELECT j.error_count, j.error_sample::text AS error_sample
                FROM ingestion_job j WHERE j.document_version_id = ?::uuid
                """, versionId);
        assertThat(((Number) job.get("error_count")).intValue()).isEqualTo(1);
        assertThat((String) job.get("error_sample")).contains("\"stage\": \"PARSE\"", "\"retries\": 3");

        // the original message is in the DLQ, with the exception in its headers
        ConsumerRecord<String, String> dead = findInDeadLetterQueue(versionId);
        assertThat(dead).as("message for version %s in %s", versionId, EventTypes.DOCUMENT_RAW_DLQ).isNotNull();
        assertThat(dead.headers().lastHeader(KafkaHeaders.DLT_EXCEPTION_MESSAGE)).isNotNull();
        assertThat(dead.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_TOPIC).value())
                .isEqualTo(EventTypes.DOCUMENT_RAW.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void personalDataAndSecrets_areRedactedBeforeChunksAndVectors() throws Exception {
        String text = "# Customer escalation " + UUID.randomUUID() + "\n"
                + "Customer VPA rahul.k@okaxis, phone +91 98765 43210, card 4111 1111 1111 1111.\n"
                + "Switch returned response code U30 with ERR-1042.\n"
                + "Repro: curl -H \"Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NSJ9.c2lnbmF0dXJlX3Zh\"\n";
        String versionId = upload("escalation-" + UUID.randomUUID() + ".md", text.getBytes(StandardCharsets.UTF_8), "CHAT_THREAD");
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(versionStatus(versionId)).isEqualTo("INDEXED"));

        // parsed JSON: placeholders instead of values, plus counts per type
        String parsedKey = jdbc.queryForObject(
                "SELECT parsed_object_key FROM document_version WHERE id = ?::uuid", String.class, versionId);
        String parsedJson = new String(s3.getObjectAsBytes(r -> r.bucket("akiip-raw-test").key(parsedKey))
                .asByteArray(), StandardCharsets.UTF_8);
        assertThat(parsedJson).contains("<VPA:", "<PHONE:", "<CARD:", ":1111>", "<SECRET:JWT>", "U30", "ERR-1042");
        assertThat((Integer) JsonPath.read(parsedJson, "$.redactions.VPA")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(parsedJson, "$.redactions.JWT")).isEqualTo(1);

        // nothing downstream ever saw the real values: chunks, chunk metadata, texts sent to the model
        List<String> chunkTexts = jdbc.queryForList(
                "SELECT content FROM chunk WHERE document_version_id = ?::uuid", String.class, versionId);
        String childMetadata = jdbc.queryForObject("""
                SELECT metadata::text FROM chunk WHERE document_version_id = ?::uuid AND chunk_level = 'CHILD'
                """, String.class, versionId);
        assertThat(childMetadata).contains("piiRedacted", "\"VPA\": 1");
        for (String leaked : List.of("rahul.k@okaxis", "98765", "4111 1111", "eyJhbGci")) {
            assertThat(chunkTexts).noneMatch(chunk -> chunk.contains(leaked));
            assertThat(parsedJson).doesNotContain(leaked);
            assertThat(fakeEmbeddings.embeddedTexts()).noneMatch(sent -> sent.contains(leaked));
        }
    }

    @Test
    void delete_hidesFromSearchAtOnce_thenPurgesChunksVectorsAndFiles() throws Exception {
        String name = "to-delete-" + UUID.randomUUID() + ".md";
        byte[] bytes = ("# Old runbook\nRestart the legacy switch adapter. " + UUID.randomUUID())
                .getBytes(StandardCharsets.UTF_8);
        String versionId = upload(name, bytes, "RUNBOOK");
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(versionStatus(versionId)).isEqualTo("INDEXED"));
        Map<String, Object> version = jdbc.queryForMap("""
                SELECT document_id::text AS document_id, raw_object_key, parsed_object_key
                FROM document_version WHERE id = ?::uuid
                """, versionId);
        String documentId = (String) version.get("document_id");
        Map<String, Object> child = jdbc.queryForMap("""
                SELECT c.id AS id, ce.embedding::text AS vector FROM chunk c JOIN chunk_embedding ce ON ce.chunk_id = c.id
                WHERE c.document_version_id = ?::uuid AND c.chunk_level = 'CHILD' LIMIT 1
                """, versionId);
        String ownVector = (String) child.get("vector");
        assertThat(nearestChunkIds(ownVector)).first().isEqualTo(child.get("id"));   // searchable before

        // only platform admins may delete
        mvc.perform(delete("/api/v1/documents/" + documentId).with(alice()))
                .andExpect(status().isForbidden());

        // step 1 (hide): when the request returns, the document is already out of search
        mvc.perform(delete("/api/v1/documents/" + documentId).with(carol()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.alreadyDeleted").value(false));
        assertThat(nearestChunkIds(ownVector)).doesNotContain((UUID) child.get("id"));
        assertThat(jdbc.queryForObject("SELECT status FROM document WHERE id = ?::uuid", String.class, documentId))
                .isEqualTo("DELETED");

        // step 2 (delete): chunk rows, vectors and both files go away in the background
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM chunk WHERE document_version_id = ?::uuid", Integer.class, versionId)).isZero());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chunk_embedding WHERE chunk_id = ?",
                Integer.class, child.get("id"))).isZero();
        await().atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(objectExists((String) version.get("raw_object_key"))).isFalse();
            assertThat(objectExists((String) version.get("parsed_object_key"))).isFalse();
        });

        // deleting again is harmless; another tenant can't even see it
        mvc.perform(delete("/api/v1/documents/" + documentId).with(carol()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.alreadyDeleted").value(true));
        mvc.perform(delete("/api/v1/documents/" + documentId).with(admin(UUID.randomUUID().toString())))
                .andExpect(status().isNotFound());

        // uploading the same file again brings the document back as version 2
        String body = mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", name, "application/octet-stream", bytes))
                        .with(alice()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.versionNo").value(2))
                .andExpect(jsonPath("$.documentId").value(documentId))
                .andReturn().getResponse().getContentAsString();
        String v2 = JsonPath.read(body, "$.documentVersionId");
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(versionStatus(v2)).isEqualTo("INDEXED"));
        assertThat(jdbc.queryForObject("SELECT status FROM document WHERE id = ?::uuid", String.class, documentId))
                .isEqualTo("ACTIVE");
    }

    // ------------------------------------------------------------------ helpers

    /** Uploads through the real API and returns the new document version id. */
    private String upload(String name, byte[] bytes, String docType) throws Exception {
        String body = mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", name, "application/octet-stream", bytes))
                        .param("docType", docType)
                        .with(alice()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.documentVersionId");
    }

    private String versionStatus(String versionId) {
        return jdbc.queryForObject("SELECT status FROM document_version WHERE id = ?::uuid", String.class, versionId);
    }

    private String jobStatus(String versionId) {
        return jdbc.queryForObject("SELECT status FROM ingestion_job WHERE document_version_id = ?::uuid",
                String.class, versionId);
    }

    private ConsumerRecord<String, String> findInDeadLetterQueue(String versionId) {
        Properties config = new Properties();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, redpanda.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, "dlq-test-" + UUID.randomUUID());
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(EventTypes.DOCUMENT_RAW_DLQ));
            long deadline = System.currentTimeMillis() + TIMEOUT.toMillis();
            while (System.currentTimeMillis() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofSeconds(1))) {
                    if (record.value() != null && record.value().contains(versionId)) {
                        return record;
                    }
                }
            }
        }
        return null;
    }

    private List<UUID> nearestChunkIds(String vectorLiteral) {
        return chunkEmbeddings.findNearestChunkIds(UUID.fromString(DEV_TENANT), vectorLiteral, 5);
    }

    private boolean objectExists(String key) {
        try {
            s3.headObject(r -> r.bucket("akiip-raw-test").key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    /** carol is in the platform-admins group (see the Keycloak realm), so she may delete documents. */
    private static RequestPostProcessor carol() {
        return admin(DEV_TENANT);
    }

    private static RequestPostProcessor admin(String tenant) {
        return jwt()
                .jwt(token -> token.subject("sub-carol")
                        .claim("preferred_username", "carol")
                        .claim("tenant_id", tenant)
                        .claim("groups", List.of("platform-admins")))
                .authorities(new KeycloakGroupsAuthoritiesConverter());
    }

    private static RequestPostProcessor alice() {
        return jwt()
                .jwt(token -> token.subject("sub-alice")
                        .claim("preferred_username", "alice")
                        .claim("tenant_id", DEV_TENANT)
                        .claim("groups", List.of("payments-team")))
                .authorities(new KeycloakGroupsAuthoritiesConverter());
    }
}
