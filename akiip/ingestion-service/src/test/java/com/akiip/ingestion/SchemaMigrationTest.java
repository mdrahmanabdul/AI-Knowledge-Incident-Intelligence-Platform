package com.akiip.ingestion;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Day 3 "done when" #1: Flyway runs on startup and creates the whole schema. */
@SpringBootTest(properties = {
        // no Kafka in this test: don't publish the outbox, don't start the workers, don't create topics
        "akiip.outbox.relay.enabled=false",
        "akiip.parser.enabled=false",
        "akiip.chunker.enabled=false",
        "akiip.embedder.enabled=false",
        "akiip.purger.enabled=false",
        "spring.kafka.admin.auto-create=false"
})
@Import(PostgresTestContainerConfig.class)
class SchemaMigrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void flywayAppliedV1Successfully() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success",
                Integer.class);

        assertThat(applied).isEqualTo(1);
    }

    @Test
    void flywayAppliedV2UploadMigration() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '2' AND success",
                Integer.class);

        assertThat(applied).isEqualTo(1);
    }

    @Test
    void flywayAppliedV3EmbeddingMigration_vectorsAre768Dimensions() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '3' AND success", Integer.class);
        String columnType = jdbc.queryForObject("""
                SELECT format_type(a.atttypid, a.atttypmod) FROM pg_attribute a
                WHERE a.attrelid = 'chunk_embedding'::regclass AND a.attname = 'embedding'
                """, String.class);
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_name = 'embedding_cache'", String.class);

        assertThat(applied).isEqualTo(1);
        assertThat(columnType).isEqualTo("vector(768)");
        assertThat(tables).containsExactly("embedding_cache");
    }

    @Test
    void flywayAppliedV4AndV5_keywordSearchColumnAndRetrievalLog() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version IN ('4', '5') AND success", Integer.class);
        String generated = jdbc.queryForObject("""
                SELECT is_generated FROM information_schema.columns
                WHERE table_name = 'chunk' AND column_name = 'search_tsv'
                """, String.class);
        // the same normalisation query-service applies to questions (Day 10)
        String normalised = jdbc.queryForObject("SELECT akiip_search_text('ERR-1042 <VPA:5d1e9a07> payments.events')",
                String.class);
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_name = 'retrieval_log'", String.class);

        assertThat(applied).isEqualTo(2);
        assertThat(generated).isEqualTo("ALWAYS");
        assertThat(normalised).isEqualTo("ERR 1042  VPA 5d1e9a07  payments events");
        assertThat(tables).containsExactly("retrieval_log");
    }

    @Test
    void devTenantIsSeeded() {
        Integer tenants = jdbc.queryForObject(
                "SELECT count(*) FROM tenant WHERE id = '00000000-0000-0000-0000-000000000001'",
                Integer.class);

        assertThat(tenants).isEqualTo(1);
    }

    @Test
    void allNineTablesExist() {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                """, String.class);

        assertThat(tables).contains(
                "tenant", "app_user", "source_connector", "ingestion_job",
                "document", "document_version", "chunk", "chunk_embedding", "outbox");
    }

    @Test
    void pgvectorExtensionIsInstalled() {
        List<String> extensions = jdbc.queryForList(
                "SELECT extname FROM pg_extension WHERE extname = 'vector'", String.class);

        assertThat(extensions).containsExactly("vector");
    }

    @Test
    void days13To26MigrationsApplied_V6toV11() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version IN ('6','7','8','9','10','11') AND success",
                Integer.class);
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' AND table_name IN
                ('conversation', 'message', 'message_feedback', 'llm_usage', 'llm_cache', 'incident', 'incident_event',
                 'incident_briefing', 'postmortem_draft', 'tool', 'tool_action', 'audit_event', 'prompt_template')
                ORDER BY table_name""", String.class);
        String aclColumn = jdbc.queryForObject("""
                SELECT data_type FROM information_schema.columns WHERE table_name = 'document' AND column_name = 'allowed_groups'
                """, String.class);

        assertThat(applied).isEqualTo(6);
        assertThat(tables).hasSize(13);
        assertThat(aclColumn).isEqualTo("ARRAY");
    }
}
