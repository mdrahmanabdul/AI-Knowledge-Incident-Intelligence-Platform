package com.akiip.query.adapter.out.persistence;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.query.FakeEmbeddings;
import com.akiip.query.FakeSearchModelsConfig;
import com.akiip.query.PostgresTestContainerConfig;
import com.akiip.query.SearchTestData;
import com.akiip.query.application.port.out.ChunkSearchPort;
import com.akiip.query.domain.search.ChunkHit;
import com.akiip.query.domain.search.SearchFilter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Day 10 "done when": both searches return results for sample queries, including exact error codes,
 * and the tenant / doc-type / is_latest / deleted filters hold. Real PostgreSQL + pgvector (Docker).
 */
@SpringBootTest
@Import({PostgresTestContainerConfig.class, FakeSearchModelsConfig.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PgChunkSearchAdapterTest {

    @Autowired
    ChunkSearchPort search;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PiiRedactor redactor;

    SearchTestData data;

    @BeforeAll
    void insertKnowledgeBase() {
        data = SearchTestData.insert(jdbc, redactor);
    }

    // ---------------------------------------------------------------- keyword search

    @Test
    void keywordSearch_findsExactErrorCodes() {
        assertThat(ids(search.keywordSearch(all(), "ERR-1042", 10))).first().isEqualTo(data.upiSymptomsChunk);
        assertThat(ids(search.keywordSearch(all(), "U30", 10))).containsExactly(data.upiSymptomsChunk);
        // the code written differently still matches: "ERR 1042", lower case
        assertThat(ids(search.keywordSearch(all(), "err 1042", 10))).first().isEqualTo(data.upiSymptomsChunk);
    }

    @Test
    void keywordSearch_matchesAnyWord_andStems() {
        // OR semantics: "what", "check", "keeps" are not in the chunk, it is still found through
        // "ledger", "writer", "consumer", "group"; "lagging" is stemmed to "lag", which is in its section path.
        List<ChunkHit> hits = search.keywordSearch(all(),
                "what should I check when the ledger-writer consumer group keeps lagging?", 10);

        assertThat(ids(hits)).first().isEqualTo(data.kafkaChunk);
        assertThat(hits.getFirst().title()).isEqualTo("Kafka Consumer Lag Runbook");
        assertThat(hits.getFirst().score()).isPositive();
    }

    @Test
    void keywordSearch_neverReturnsHiddenChunks() {
        for (String query : List.of("ERR-1042", "refunds paid twice", "ledger-writer consumer group", "U30")) {
            assertThat(ids(search.keywordSearch(all(), query, 50))).doesNotContainAnyElementsOf(data.hiddenChunks);
        }
    }

    @Test
    void keywordSearch_filtersByDocumentType() {
        assertThat(ids(search.keywordSearch(only("POSTMORTEM"), "refunds paid twice", 10)))
                .containsExactly(data.refundChunk);
        assertThat(search.keywordSearch(only("RUNBOOK"), "refunds paid twice", 10)).isEmpty();
    }

    @Test
    void keywordSearch_findsRedactionPlaceholders() {
        // the question is redacted with the same key -> same placeholder -> same words
        String question = redactor.redact("complaints from " + SearchTestData.PAYMENT_VPA).text();

        assertThat(question).contains("<VPA:");
        assertThat(ids(search.keywordSearch(all(), question, 10))).first().isEqualTo(data.escalationChunk);
    }

    @Test
    void keywordSearch_withOnlyStopWords_returnsNothing() {
        assertThat(search.keywordSearch(all(), "the of and", 10)).isEmpty();
    }

    // ---------------------------------------------------------------- vector search

    @Test
    void vectorSearch_returnsNearestChunksFirst() {
        List<ChunkHit> hits = search.vectorSearch(all(), FakeEmbeddings.embed("duplicate refunds paid twice"), 10);

        assertThat(ids(hits)).first().isEqualTo(data.refundChunk);
        assertThat(hits.getFirst().score()).isGreaterThan(hits.getLast().score());   // similarity, best first
        assertThat(hits.getFirst().parentChunkId()).isNull();
    }

    @Test
    void vectorSearch_neverReturnsHiddenChunks_evenWhenTheyAreTheClosest() {
        // the exact text of the hidden chunks: they would be the nearest vectors without the filters
        float[] bait = FakeEmbeddings.embed(
                "ERR-1042 U30 refunds paid twice ledger-writer consumer group escalation collect requests");

        List<ChunkHit> hits = search.vectorSearch(all(), bait, 50);

        assertThat(hits).isNotEmpty();
        assertThat(ids(hits)).doesNotContainAnyElementsOf(data.hiddenChunks);
        assertThat(hits).allSatisfy(hit -> assertThat(hit.title()).isNotIn("Other tenant runbook", "Deleted Runbook"));
    }

    @Test
    void vectorSearch_appliesDocTypeFilterAndLimit() {
        List<ChunkHit> runbooks = search.vectorSearch(only("RUNBOOK"), FakeEmbeddings.embed("refunds"), 50);
        List<ChunkHit> two = search.vectorSearch(all(), FakeEmbeddings.embed("refunds"), 2);

        assertThat(runbooks).extracting(ChunkHit::docType).containsOnly("RUNBOOK");
        assertThat(ids(runbooks)).containsExactlyInAnyOrder(
                data.upiSymptomsChunk, data.upiMitigationChunk, data.kafkaChunk);
        assertThat(two).hasSize(2);
    }

    @Test
    void vectorSearch_rejectsVectorsOfTheWrongSize() {
        assertThatThrownBy(() -> search.vectorSearch(all(), new float[1024], 5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("768");
    }

    @Test
    void vectorLiteral_isPgvectorTextFormat() {
        assertThat(PgChunkSearchAdapter.vectorLiteral(new float[]{0.5f, -1f, 0.000001f}))
                .isEqualTo("[0.5,-1.0,1.0E-6]");
    }

    // ---------------------------------------------------------------- helpers

    private SearchFilter all() {
        return new SearchFilter(data.tenantId, Set.of());
    }

    private SearchFilter only(String docType) {
        return new SearchFilter(data.tenantId, Set.of(docType));
    }

    private static List<UUID> ids(List<ChunkHit> hits) {
        return hits.stream().map(ChunkHit::chunkId).toList();
    }
}
