package com.akiip.query.adapter.in.web;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.query.FakeLlmConfig;
import com.akiip.query.FakeLlmConfig.FakeLlm;
import com.akiip.query.FakeSearchModelsConfig;
import com.akiip.query.PostgresTestContainerConfig;
import com.akiip.query.SearchTestData;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Days 13-17 "done when": grounded answers with verified citations, abstention, citation preview, conversations
 * with follow-up rewriting, streamed answers, feedback, and per-document permissions. Real PostgreSQL; fake
 * embedding model, reranker and LLM.
 */
@SpringBootTest
@Import({PostgresTestContainerConfig.class, FakeSearchModelsConfig.class, FakeLlmConfig.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AnswerApiTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PiiRedactor redactor;

    @Autowired
    FakeLlm llm;

    MockMvc mvc;
    SearchTestData data;

    @BeforeAll
    void insertKnowledgeBase() {
        data = SearchTestData.insert(jdbc, redactor);
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        llm.reset();
    }

    // --- Day 13-14: one-shot grounded answer --------------------------------------------------------------

    @Test
    void query_answersFromTheSources_withVerifiedCitations() throws Exception {
        String body = postJson("/api/v1/query", "{\"question\": \"ERR-1042 issuer response U30\"}", alice())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.abstained").value(false))
                .andExpect(jsonPath("$.answer").value(containsString("[1]")))
                .andExpect(jsonPath("$.citations[0].n").value(1))
                .andExpect(jsonPath("$.citations[0].title").value("UPI Switch Timeout Runbook"))
                .andExpect(jsonPath("$.citations[0].verified").value(true))
                .andExpect(jsonPath("$.citations[0].versionNo").value(1))
                .andExpect(jsonPath("$.groundedness").value(1.0))
                .andExpect(jsonPath("$.confidence").value(notNullValue()))
                .andExpect(jsonPath("$.retrievalLogId").value(notNullValue()))
                .andExpect(jsonPath("$.timingsMs.generate").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();

        // small-to-big: the model read the PARENT section of the matched chunk
        assertThat(llm.requests.getFirst().messages().getFirst().content())
                .contains("Parent section of the UPI switch timeout runbook");
        List<String> sourceChunks = JsonPath.read(body, "$.sources[*].chunkId");
        assertThat(sourceChunks).contains(data.upiSymptomsChunk.toString());
    }

    @Test
    void query_offTopic_abstainsWithoutCallingTheModel() throws Exception {
        postJson("/api/v1/query", "{\"question\": \"canteen lunch menu pizza\"}", alice())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.abstained").value(true))
                .andExpect(jsonPath("$.confidence").value("NONE"))
                .andExpect(jsonPath("$.citations", hasSize(0)));
        assertThat(llm.requests).isEmpty();
    }

    @Test
    void query_modelDown_is503ProblemJson() throws Exception {
        llm.behaviour = request -> {
            throw new com.akiip.query.application.port.out.LlmUnavailableException("Connection refused: localhost:11434");
        };
        postJson("/api/v1/query", "{\"question\": \"ERR-1042 issuer response U30\"}", alice())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value(containsString("llm-unavailable")));
    }

    @Test
    void chunkPreview_showsTheTextAndItsParent_onlyInsideTheTenant() throws Exception {
        mvc.perform(get("/api/v1/chunks/" + data.upiSymptomsChunk).with(alice()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("ERR-1042")))
                .andExpect(jsonPath("$.parentContent").value(containsString("Parent section")))
                .andExpect(jsonPath("$.latest").value(true))
                .andExpect(jsonPath("$.deleted").value(false));

        mvc.perform(get("/api/v1/chunks/" + data.upiSymptomsChunk).with(user(data.otherTenantId.toString(), "sub-eve", "payments-team")))
                .andExpect(status().isNotFound());
    }

    // --- Day 15-16: conversations, streaming, feedback ------------------------------------------------------

    @Test
    void conversation_firstQuestion_setsTheTitle_followUpIsRewritten() throws Exception {
        String id = createConversation();

        postJson("/api/v1/conversations/" + id + "/messages", "{\"content\": \"ERR-1042 issuer response U30\"}", alice())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value(notNullValue()))
                .andExpect(jsonPath("$.abstained").value(false));
        assertThat(llm.requests).extracting(r -> r.purpose()).containsExactly("ANSWER");

        postJson("/api/v1/conversations/" + id + "/messages", "{\"content\": \"and what if that keeps happening?\"}", alice())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question").value("and what if that keeps happening? (standalone)"));
        assertThat(llm.requests).extracting(r -> r.purpose()).containsExactly("ANSWER", "REWRITE", "ANSWER");
        assertThat(llm.requests.get(1).messages().getFirst().content())
                .contains("User: ERR-1042 issuer response U30", "Last question: and what if that keeps happening?");

        mvc.perform(get("/api/v1/conversations/" + id).with(alice()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversation.title").value("ERR-1042 issuer response U30"))
                .andExpect(jsonPath("$.messages", hasSize(4)))
                .andExpect(jsonPath("$.messages[0].role").value("USER"))
                .andExpect(jsonPath("$.messages[1].role").value("ASSISTANT"))
                .andExpect(jsonPath("$.messages[1].citations[0].n").value(1));

        mvc.perform(get("/api/v1/conversations").with(alice()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].messageCount").value(4));
    }

    @Test
    void conversation_ofSomeoneElse_is404() throws Exception {
        String id = createConversation();
        mvc.perform(get("/api/v1/conversations/" + id).with(user(data.tenantId.toString(), "sub-bob", "payments-team")))
                .andExpect(status().isNotFound());
    }

    @Test
    void streamedAnswer_sendsStatusSourcesTokensAndDone() throws Exception {
        String id = createConversation();
        MvcResult result = mvc.perform(post("/api/v1/conversations/" + id + "/messages").with(alice())
                        .accept(MediaType.TEXT_EVENT_STREAM).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\": \"ERR-1042 issuer response U30\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        result.getAsyncResult(20_000);
        String stream = result.getResponse().getContentAsString();

        assertThat(stream).contains("event:status", "\"stage\":\"retrieving\"", "event:sources", "event:token",
                "event:done", "\"messageId\"");
        assertThat(stream.indexOf("event:sources")).isLessThan(stream.indexOf("event:token"));
        assertThat(stream.indexOf("event:token")).isLessThan(stream.indexOf("event:done"));
    }

    @Test
    void feedback_isStoredOncePerUser_andValidated() throws Exception {
        String id = createConversation();
        String answer = postJson("/api/v1/conversations/" + id + "/messages", "{\"content\": \"ERR-1042 issuer response U30\"}", alice())
                .andReturn().getResponse().getContentAsString();
        String messageId = JsonPath.read(answer, "$.messageId");

        postJson("/api/v1/messages/" + messageId + "/feedback",
                "{\"rating\": \"DOWN\", \"reasons\": [\"bad_citation\"], \"comment\": \"wrong step\"}", alice())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rating").value("DOWN"))
                .andExpect(jsonPath("$.reasons[0]").value("BAD_CITATION"));
        postJson("/api/v1/messages/" + messageId + "/feedback", "{\"rating\": \"UP\", \"reasons\": [\"HELPFUL\"]}", alice())
                .andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT rating FROM message_feedback WHERE message_id = ?::uuid", String.class, messageId))
                .containsExactly("UP");

        postJson("/api/v1/messages/" + messageId + "/feedback", "{\"rating\": \"MEH\"}", alice())
                .andExpect(status().isBadRequest());
        postJson("/api/v1/messages/" + messageId + "/feedback", "{\"rating\": \"UP\"}",
                user(data.tenantId.toString(), "sub-bob", "payments-team"))
                .andExpect(status().isNotFound());
    }

    // --- Day 17: per-document permissions ------------------------------------------------------------------

    @Test
    void restrictedDocument_isOnlyFoundAndPreviewedByItsGroups() throws Exception {
        SearchTestData restricted = SearchTestData.insert(jdbc, redactor);
        jdbc.update("UPDATE document SET allowed_groups = '{sre}' WHERE id = (SELECT document_id FROM chunk WHERE id = ?)",
                restricted.kafkaChunk);
        String tenant = restricted.tenantId.toString();
        String query = "{\"query\": \"consumer group ledger-writer falls behind rebalance storms\", \"rerank\": false}";

        String asPayments = postJson("/api/v1/search", query, user(tenant, "sub-alice", "payments-team"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> paymentsResults = JsonPath.read(asPayments, "$.results[*].chunkId");
        assertThat(paymentsResults).doesNotContain(restricted.kafkaChunk.toString());

        String asSre = postJson("/api/v1/search", query, user(tenant, "sub-sam", "sre"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> sreResults = JsonPath.read(asSre, "$.results[*].chunkId");
        assertThat(sreResults.getFirst()).isEqualTo(restricted.kafkaChunk.toString());

        mvc.perform(get("/api/v1/chunks/" + restricted.kafkaChunk).with(user(tenant, "sub-alice", "payments-team")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/chunks/" + restricted.kafkaChunk).with(user(tenant, "sub-sam", "sre")))
                .andExpect(status().isOk());
    }

    // --- helpers ---------------------------------------------------------------------------------------------

    private String createConversation() throws Exception {
        String body = mvc.perform(post("/api/v1/conversations").with(alice()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("New conversation"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private ResultActions postJson(String path, String json, RequestPostProcessor user) throws Exception {
        return mvc.perform(post(path).with(user).accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private RequestPostProcessor alice() {
        return user(data.tenantId.toString(), "sub-alice", "payments-team");
    }

    private static RequestPostProcessor user(String tenant, String subject, String group) {
        return jwt().jwt(token -> token.subject(subject)
                .claim("preferred_username", subject.replace("sub-", ""))
                .claim("tenant_id", tenant)
                .claim("groups", List.of(group)));
    }
}
