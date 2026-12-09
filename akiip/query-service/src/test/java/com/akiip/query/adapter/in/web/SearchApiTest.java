package com.akiip.query.adapter.in.web;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.query.FakeSearchModelsConfig;
import com.akiip.query.FakeSearchModelsConfig.FakeQueryEmbeddings;
import com.akiip.query.FakeSearchModelsConfig.FakeReranker;
import com.akiip.query.PostgresTestContainerConfig;
import com.akiip.query.SearchTestData;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Days 11-12 "done when": POST /api/v1/search returns fused results with keyword and vector ranks per
 * result, reranks them, still works with the reranker (or the embedding model) stopped, and writes a
 * retrieval_log row. Real PostgreSQL; fake embedding model and reranker.
 */
@SpringBootTest
@Import({PostgresTestContainerConfig.class, FakeSearchModelsConfig.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SearchApiTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PiiRedactor redactor;

    @Autowired
    FakeQueryEmbeddings embeddings;

    @Autowired
    FakeReranker reranker;

    MockMvc mvc;
    SearchTestData data;

    @BeforeAll
    void insertKnowledgeBase() {
        data = SearchTestData.insert(jdbc, redactor);
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void modelsBackOn() {
        embeddings.down = false;
        reranker.down = false;
    }

    @Test
    void search_withoutToken_is401() throws Exception {
        mvc.perform(post("/api/v1/search").contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"ERR-1042\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void hybridSearch_fusesBothMethods_reranks_andLogs() throws Exception {
        String body = search("{\"query\": \"ERR-1042 issuer response U30\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("HYBRID"))
                .andExpect(jsonPath("$.reranked").value(true))
                .andExpect(jsonPath("$.rerankFallback").value(nullValue()))
                .andExpect(jsonPath("$.abstained").value(false))
                .andExpect(jsonPath("$.results", hasSize(lessThanOrEqualTo(8))))
                .andExpect(jsonPath("$.results[0].chunkId").value(data.upiSymptomsChunk.toString()))
                .andExpect(jsonPath("$.results[0].title").value("UPI Switch Timeout Runbook"))
                .andExpect(jsonPath("$.results[0].parentChunkId").value(data.upiParentChunk.toString()))
                .andExpect(jsonPath("$.results[0].keywordRank").value(1))
                .andExpect(jsonPath("$.results[0].vectorRank").value(notNullValue()))
                .andExpect(jsonPath("$.results[0].rerankScore").value(notNullValue()))
                .andExpect(jsonPath("$.timingsMs.keyword").value(notNullValue()))
                .andExpect(jsonPath("$.timingsMs.rerank").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();

        List<String> returned = JsonPath.read(body, "$.results[*].chunkId");
        assertThat(returned).doesNotContainAnyElementsOf(data.hiddenChunks.stream().map(Object::toString).toList());

        String logId = JsonPath.read(body, "$.retrievalLogId");
        Map<String, Object> log = jdbc.queryForMap("""
                SELECT tenant_id::text AS tenant, user_subject, query_text, mode, reranked, results::text AS results,
                       keyword_hits, vector_hits, latency_ms
                FROM retrieval_log WHERE id = ?::uuid
                """, logId);
        assertThat(log.get("tenant")).isEqualTo(data.tenantId.toString());
        assertThat(log.get("user_subject")).isEqualTo("sub-alice");
        assertThat(log.get("query_text")).isEqualTo("ERR-1042 issuer response U30");
        assertThat(log.get("mode")).isEqualTo("HYBRID");
        assertThat(log.get("reranked")).isEqualTo(true);
        assertThat((String) log.get("results")).contains(data.upiSymptomsChunk.toString(), "\"keywordRank\": 1");
        assertThat((Integer) log.get("keyword_hits")).isPositive();
        assertThat((Integer) log.get("vector_hits")).isPositive();
    }

    @Test
    void withoutRerank_returnsAllFusedCandidatesWithBothRanks() throws Exception {
        String body = search("{\"query\": \"refunds paid twice\", \"rerank\": false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reranked").value(false))
                .andExpect(jsonPath("$.rerankFallback").value(nullValue()))
                .andExpect(jsonPath("$.results[0].chunkId").value(data.refundChunk.toString()))
                .andExpect(jsonPath("$.results[0].keywordRank").value(1))
                .andExpect(jsonPath("$.results[0].vectorRank").value(1))
                .andExpect(jsonPath("$.results[0].fusedRank").value(1))
                .andExpect(jsonPath("$.results[0].rrfScore").value(0.0328))      // 1/61 + 1/61
                .andExpect(jsonPath("$.results[0].rerankScore").value(nullValue()))
                .andReturn().getResponse().getContentAsString();

        // vector search returns every visible chunk (5), so all of them are fused candidates
        List<Integer> fusedRanks = JsonPath.read(body, "$.results[*].fusedRank");
        assertThat(fusedRanks).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void keywordAndVectorModes_runOneMethodEach() throws Exception {
        search("{\"query\": \"U30\", \"mode\": \"keyword\", \"rerank\": false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("KEYWORD"))
                .andExpect(jsonPath("$.vectorHits").value(0))
                .andExpect(jsonPath("$.results", hasSize(1)))
                .andExpect(jsonPath("$.results[0].chunkId").value(data.upiSymptomsChunk.toString()))
                .andExpect(jsonPath("$.results[0].vectorRank").value(nullValue()));

        search("{\"query\": \"consumer group falls behind\", \"mode\": \"VECTOR\", \"rerank\": false, \"limit\": 1}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keywordHits").value(0))
                .andExpect(jsonPath("$.results", hasSize(1)))
                .andExpect(jsonPath("$.results[0].chunkId").value(data.kafkaChunk.toString()))
                .andExpect(jsonPath("$.results[0].keywordRank").value(nullValue()));
    }

    @Test
    void docTypeFilter_isApplied() throws Exception {
        search("{\"query\": \"timeout\", \"docTypes\": [\"postmortem\"], \"rerank\": false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[*].docType").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.is("POSTMORTEM"))));
    }

    @Test
    void rerankerStopped_searchStillAnswersInFusedOrder() throws Exception {
        reranker.down = true;

        search("{\"query\": \"ERR-1042\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reranked").value(false))
                .andExpect(jsonPath("$.rerankFallback").value(org.hamcrest.Matchers.containsString("not reachable")))
                .andExpect(jsonPath("$.results", hasSize(lessThanOrEqualTo(8))))
                .andExpect(jsonPath("$.results[0].chunkId").value(data.upiSymptomsChunk.toString()))
                .andExpect(jsonPath("$.results[0].rerankScore").value(nullValue()));
    }

    @Test
    void embeddingModelStopped_hybridFallsBackToKeywords_vectorModeIs503() throws Exception {
        embeddings.down = true;

        search("{\"query\": \"ERR-1042\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vectorHits").value(0))
                .andExpect(jsonPath("$.warnings[0]").value(org.hamcrest.Matchers.containsString("Vector search skipped")))
                .andExpect(jsonPath("$.results[0].chunkId").value(data.upiSymptomsChunk.toString()));

        search("{\"query\": \"ERR-1042\", \"mode\": \"VECTOR\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value("https://akiip.dev/problems/search-unavailable"));
    }

    @Test
    void personalDataInTheQuery_isRedacted_andStillMatchesThePlaceholder() throws Exception {
        String body = search("{\"query\": \"why did " + SearchTestData.PAYMENT_VPA + " complain\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queryRedacted").value(true))
                .andExpect(jsonPath("$.query").value(org.hamcrest.Matchers.containsString("<VPA:")))
                .andExpect(jsonPath("$.results[0].chunkId").value(data.escalationChunk.toString()))
                .andReturn().getResponse().getContentAsString();

        String logId = JsonPath.read(body, "$.retrievalLogId");   // a String variable: passed as one vararg, not as Object[]
        String logged = jdbc.queryForObject("SELECT query_text FROM retrieval_log WHERE id = ?::uuid", String.class, logId);
        assertThat(logged).contains("<VPA:").doesNotContain(SearchTestData.PAYMENT_VPA);
        assertThat(body).doesNotContain(SearchTestData.PAYMENT_VPA);
    }

    @Test
    void nothingRelevant_abstains() throws Exception {
        search("{\"query\": \"quantum chocolate recipe\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reranked").value(true))
                .andExpect(jsonPath("$.topScore").value(0.0))
                .andExpect(jsonPath("$.abstained").value(true));
    }

    @Test
    void invalidRequests_are400ProblemJson() throws Exception {
        search("{\"query\": \"   \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://akiip.dev/problems/invalid-search"));
        search("{\"query\": \"x\", \"docTypes\": [\"NOVEL\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("NOVEL")));
        search("{\"query\": \"x\", \"mode\": \"FUZZY\"}")
                .andExpect(status().isBadRequest());
        search("{\"query\": \"x\", \"limit\": 500}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void otherTenant_seesNoneOfTheseDocuments() throws Exception {
        String body = mvc.perform(post("/api/v1/search").with(user(data.otherTenantId.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\": \"refunds paid twice consumer group\", \"rerank\": false}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<String> titles = JsonPath.read(body, "$.results[*].title");
        assertThat(titles).containsOnly("Other tenant runbook");
    }

    private ResultActions search(String json) throws Exception {
        return mvc.perform(post("/api/v1/search").with(user(data.tenantId.toString()))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static RequestPostProcessor user(String tenant) {
        return jwt().jwt(token -> token.subject("sub-alice")
                .claim("preferred_username", "alice")
                .claim("tenant_id", tenant)
                .claim("groups", List.of("payments-team")));
    }
}
