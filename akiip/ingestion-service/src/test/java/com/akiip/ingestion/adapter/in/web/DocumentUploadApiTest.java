package com.akiip.ingestion.adapter.in.web;

import com.akiip.commons.security.KeycloakGroupsAuthoritiesConverter;
import com.akiip.ingestion.ObjectStoreTestContainerConfig;
import com.akiip.ingestion.PostgresTestContainerConfig;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Day 5 "done when": an upload lands in object storage, creates document + version + job + outbox
 * rows in one go, a re-upload of the same bytes is recognised by its SHA-256, and the job can be polled.
 *
 * Real PostgreSQL and real RustFS run in Docker. No test transaction/rollback here (the upload
 * commits on its own), so every test uses unique file names and contents.
 */
@SpringBootTest(properties = {
        // no Kafka in this test: don't publish the outbox, don't start the workers, don't create topics
        "akiip.outbox.relay.enabled=false",
        "akiip.parser.enabled=false",
        "akiip.chunker.enabled=false",
        "akiip.embedder.enabled=false",
        "akiip.purger.enabled=false",
        "spring.kafka.admin.auto-create=false"
})
@Import({PostgresTestContainerConfig.class, ObjectStoreTestContainerConfig.class})
class DocumentUploadApiTest {

    /** Seeded by db/dev/R__dev_seed.sql, same id as the Keycloak realm's tenant_id claim. */
    private static final String DEV_TENANT = "00000000-0000-0000-0000-000000000001";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired S3Client s3;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void newFile_isStored_andRecordedWithJobAndOutboxEvent() throws Exception {
        String name = "upi-timeout-runbook-" + UUID.randomUUID() + ".md";
        byte[] bytes = ("# UPI timeout runbook\nRestart the switch adapter. " + UUID.randomUUID())
                .getBytes(StandardCharsets.UTF_8);

        String body = mvc.perform(multipart("/api/v1/documents")
                        .file(file(name, bytes))
                        .param("docType", "RUNBOOK")
                        .with(user("alice", DEV_TENANT)))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", containsString("/api/v1/ingestion-jobs/")))
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.versionNo").value(1))
                .andExpect(jsonPath("$.contentHash").value(sha256(bytes)))
                .andReturn().getResponse().getContentAsString();

        String documentId = JsonPath.read(body, "$.documentId");
        String versionId = JsonPath.read(body, "$.documentVersionId");
        String jobId = JsonPath.read(body, "$.ingestionJobId");

        // document + version
        Map<String, Object> document = jdbc.queryForMap(
                "SELECT title, doc_type, mime_type, current_version_id::text AS current FROM document WHERE id = ?::uuid",
                documentId);
        assertThat(document.get("title")).isEqualTo(name.substring(0, name.length() - 3));
        assertThat(document.get("doc_type")).isEqualTo("RUNBOOK");
        assertThat(document.get("mime_type")).isEqualTo("text/markdown");
        assertThat(document.get("current")).isEqualTo(versionId);

        Map<String, Object> version = jdbc.queryForMap(
                "SELECT content_hash, raw_object_key, size_bytes, author, status FROM document_version WHERE id = ?::uuid",
                versionId);
        assertThat(version.get("content_hash")).isEqualTo(sha256(bytes));
        assertThat(version.get("raw_object_key")).isEqualTo("tenants/" + DEV_TENANT + "/raw/" + sha256(bytes));
        assertThat(((Number) version.get("size_bytes")).longValue()).isEqualTo(bytes.length);
        assertThat(version.get("author")).isEqualTo("alice");
        assertThat(version.get("status")).isEqualTo("RECEIVED");

        // job
        Map<String, Object> job = jdbc.queryForMap(
                "SELECT type, status, document_version_id::text AS version FROM ingestion_job WHERE id = ?::uuid", jobId);
        assertThat(job.get("type")).isEqualTo("UPLOAD");
        assertThat(job.get("status")).isEqualTo("QUEUED");
        assertThat(job.get("version")).isEqualTo(versionId);

        // outbox event, written in the same transaction
        List<Map<String, Object>> events = jdbc.queryForList(
                "SELECT event_type, payload::text AS payload, published_at FROM outbox WHERE aggregate_id = ?::uuid",
                documentId);
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().get("event_type")).isEqualTo("document.raw.v1");
        assertThat(events.getFirst().get("published_at")).isNull();
        String payload = (String) events.getFirst().get("payload");
        assertThat((String) JsonPath.read(payload, "$.documentVersionId")).isEqualTo(versionId);
        assertThat((String) JsonPath.read(payload, "$.ingestionJobId")).isEqualTo(jobId);
        assertThat((String) JsonPath.read(payload, "$.rawObjectUri")).startsWith("s3://akiip-raw-test/tenants/");

        // the raw bytes really are in object storage
        String key = "tenants/" + DEV_TENANT + "/raw/" + sha256(bytes);
        byte[] stored = s3.getObjectAsBytes(r -> r.bucket("akiip-raw-test").key(key)).asByteArray();
        assertThat(stored).isEqualTo(bytes);
    }

    @Test
    void sameBytesTwice_isADuplicate_andNothingNewIsQueued() throws Exception {
        String name = "postmortem-" + UUID.randomUUID() + ".txt";
        byte[] bytes = ("Postmortem: RuPay settlement delay " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);

        String first = mvc.perform(multipart("/api/v1/documents").file(file(name, bytes)).with(user("alice", DEV_TENANT)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        // Same content, even under another name, is recognised by its SHA-256.
        mvc.perform(multipart("/api/v1/documents").file(file("copy-of-" + name, bytes)).with(user("bob", DEV_TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true))
                .andExpect(jsonPath("$.documentId").value((String) JsonPath.read(first, "$.documentId")))
                .andExpect(jsonPath("$.ingestionJobId").value((String) JsonPath.read(first, "$.ingestionJobId")));

        String documentId = JsonPath.read(first, "$.documentId");
        assertThat(count("SELECT count(*) FROM document_version WHERE document_id = ?::uuid", documentId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outbox WHERE aggregate_id = ?::uuid", documentId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM document WHERE external_id = ?", "copy-of-" + name)).isZero();
    }

    @Test
    void sameBytesAfterAFailedVersion_isProcessedAgain() throws Exception {
        String name = "retry-" + UUID.randomUUID() + ".md";
        byte[] bytes = ("# Retry me " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);

        String first = mvc.perform(multipart("/api/v1/documents").file(file(name, bytes)).with(user("alice", DEV_TENANT)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        jdbc.update("UPDATE document_version SET status = 'FAILED' WHERE id = ?::uuid",
                (String) JsonPath.read(first, "$.documentVersionId"));

        // the same bytes again are a retry, not a duplicate: a new version goes through the pipeline
        mvc.perform(multipart("/api/v1/documents").file(file(name, bytes)).with(user("alice", DEV_TENANT)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.versionNo").value(2))
                .andExpect(jsonPath("$.documentId").value((String) JsonPath.read(first, "$.documentId")));
    }

    @Test
    void sameNameWithNewContent_becomesVersion2() throws Exception {
        String name = "settlement-guide-" + UUID.randomUUID() + ".md";

        String v1 = mvc.perform(multipart("/api/v1/documents")
                        .file(file(name, ("v1 " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8)))
                        .with(user("alice", DEV_TENANT)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        String v2 = mvc.perform(multipart("/api/v1/documents")
                        .file(file(name, ("v2 " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8)))
                        .with(user("alice", DEV_TENANT)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.versionNo").value(2))
                .andExpect(jsonPath("$.documentId").value((String) JsonPath.read(v1, "$.documentId")))
                .andReturn().getResponse().getContentAsString();

        String current = jdbc.queryForObject("SELECT current_version_id::text FROM document WHERE id = ?::uuid",
                String.class, (String) JsonPath.read(v1, "$.documentId"));
        assertThat(current).isEqualTo(JsonPath.read(v2, "$.documentVersionId"));
    }

    @Test
    void jobStatus_canBePolledByTheSameTenant_butNotByAnother() throws Exception {
        String name = "api-spec-" + UUID.randomUUID() + ".yaml";
        String upload = mvc.perform(multipart("/api/v1/documents")
                        .file(file(name, ("openapi: 3.1.0 # " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8)))
                        .param("docType", "API_SPEC")
                        .param("title", "Payments API")
                        .with(user("alice", DEV_TENANT)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String jobUrl = JsonPath.read(upload, "$.jobUrl");

        mvc.perform(get(jobUrl).with(user("bob", DEV_TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.type").value("UPLOAD"))
                .andExpect(jsonPath("$.documentTitle").value("Payments API"))
                .andExpect(jsonPath("$.versionNo").value(1))
                .andExpect(jsonPath("$.versionStatus").value("RECEIVED"));

        mvc.perform(get(jobUrl).with(user("mallory", UUID.randomUUID().toString())))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void unsupportedFileType_returns415() throws Exception {
        mvc.perform(multipart("/api/v1/documents").file(file("tool.exe", new byte[]{1, 2, 3}))
                        .with(user("alice", DEV_TENANT)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().string(containsString("unsupported-file-type")));
    }

    @Test
    void emptyFile_returns400() throws Exception {
        mvc.perform(multipart("/api/v1/documents").file(file("empty.md", new byte[0]))
                        .with(user("alice", DEV_TENANT)))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("empty-file")));
    }

    @Test
    void tenantNotRegistered_returns403() throws Exception {
        mvc.perform(multipart("/api/v1/documents").file(file("notes.md", "hello".getBytes(StandardCharsets.UTF_8)))
                        .with(user("mallory", UUID.randomUUID().toString())))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("unknown-tenant")));
    }

    @Test
    void noToken_returns401() throws Exception {
        mvc.perform(multipart("/api/v1/documents").file(file("notes.md", "hello".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ helpers

    private static MockMultipartFile file(String name, byte[] bytes) {
        return new MockMultipartFile("file", name, "application/octet-stream", bytes);
    }

    /** Fake, already-validated Keycloak token (no Keycloak needed), like SecurityBaselineTest in query-service. */
    private static RequestPostProcessor user(String username, String tenant) {
        return jwt()
                .jwt(token -> token.subject("sub-" + username)
                        .claim("preferred_username", username)
                        .claim("tenant_id", tenant)
                        .claim("groups", List.of("payments-team")))
                .authorities(new KeycloakGroupsAuthoritiesConverter());
    }

    private int count(String sql, Object arg) {
        Integer n = jdbc.queryForObject(sql, Integer.class, arg);
        return n == null ? 0 : n;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
