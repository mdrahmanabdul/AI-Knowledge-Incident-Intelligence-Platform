package com.akiip.adminservice;

import com.akiip.commons.security.KeycloakGroupsAuthoritiesConverter;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Day 26 "done when": admins see usage, quality and knowledge gaps, and manage versioned prompts. */
@SpringBootTest
@Import(PostgresTestContainerConfig.class)
class AdminApiTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;

    MockMvc mvc;
    String tenant;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        tenant = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO tenant (id, name, slug) VALUES (?::uuid, 'Admin test', ?)", tenant, "admin-" + tenant);
        jdbc.update("""
                INSERT INTO llm_usage (tenant_id, user_subject, purpose, model, prompt_tokens, completion_tokens, cached, status, latency_ms)
                VALUES (?::uuid, 'sub-alice', 'ANSWER', 'qwen3:4b', 1000, 200, false, 'OK', 4000),
                       (?::uuid, 'sub-alice', 'REWRITE', 'qwen3:4b', 300, 20, true, 'CACHED', 5)""", tenant, tenant);
        for (int i = 0; i < 3; i++) {
            jdbc.update("""
                    INSERT INTO retrieval_log (id, tenant_id, user_subject, query_text, mode, abstained, top_score, latency_ms)
                    VALUES (?::uuid, ?::uuid, 'sub-alice', 'What is the VPN policy?', 'HYBRID', true, 0.02, 100)""",
                    UUID.randomUUID().toString(), tenant);
        }
    }

    @Test
    void reports_areForPlatformAdminsOnly() throws Exception {
        mvc.perform(get("/api/v1/admin/usage").with(user("alice", "sre"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/usage").with(user("carol", "platform-admins")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.requests").value(2))
                .andExpect(jsonPath("$.totals.cache_hits").value(1))
                .andExpect(jsonPath("$.byPurpose[0].purpose").value("ANSWER"))
                .andExpect(jsonPath("$.estimatedCostUsd").value(0.0));
    }

    @Test
    void knowledgeGaps_groupUnansweredQuestions() throws Exception {
        mvc.perform(get("/api/v1/admin/knowledge-gaps").with(user("carol", "platform-admins")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unanswered[0].topic").value("what is the vpn policy"))
                .andExpect(jsonPath("$.unanswered[0].times").value(3));
        mvc.perform(get("/api/v1/admin/quality").with(user("carol", "platform-admins")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.search.searches").value(3));
    }

    @Test
    void feedback_listsDislikedAnswers_withTheirReasonsAsText() throws Exception {
        String conversation = UUID.randomUUID().toString();
        String message = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO conversation (id, tenant_id, user_subject, title) VALUES (?::uuid, ?::uuid, 'sub-alice', 'VPN')",
                conversation, tenant);
        jdbc.update("""
                INSERT INTO message (id, conversation_id, tenant_id, role, content, standalone_question)
                VALUES (?::uuid, ?::uuid, ?::uuid, 'ASSISTANT', 'Use the old VPN.', 'What is the VPN policy?')""",
                message, conversation, tenant);
        jdbc.update("""
                INSERT INTO message_feedback (id, message_id, tenant_id, user_subject, rating, reasons, comment)
                VALUES (?::uuid, ?::uuid, ?::uuid, 'sub-alice', 'DOWN', ARRAY['WRONG', 'OUTDATED'], 'old policy')""",
                UUID.randomUUID().toString(), message, tenant);

        mvc.perform(get("/api/v1/admin/feedback").with(user("carol", "platform-admins")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].rating").value("DOWN"))
                .andExpect(jsonPath("$[0].reasons").value("WRONG, OUTDATED"))
                .andExpect(jsonPath("$[0].question").value("What is the VPN policy?"));
        mvc.perform(get("/api/v1/admin/knowledge-gaps").with(user("carol", "platform-admins")))
                .andExpect(jsonPath("$.disliked[0].reasons").value("WRONG, OUTDATED"))
                .andExpect(jsonPath("$.disliked[0].comment").value("old policy"));
    }

    @Test
    void prompts_areVersioned_oneActive_andMustKeepTheCoreRules() throws Exception {
        mvc.perform(post("/api/v1/admin/prompts").with(user("carol", "platform-admins")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\": \"Answer nicely.\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("NOT_FOUND")));

        String v1 = JsonPath.read(mvc.perform(post("/api/v1/admin/prompts").with(user("carol", "platform-admins"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\": \"Use only sources, cite like [1]; if absent say NOT_FOUND.\", \"note\": \"shorter\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.version").value(1))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String v2 = JsonPath.read(mvc.perform(post("/api/v1/admin/prompts").with(user("carol", "platform-admins"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\": \"Second: cite [1] or reply NOT_FOUND.\"}"))
                .andExpect(jsonPath("$.version").value(2)).andReturn().getResponse().getContentAsString(), "$.id");

        mvc.perform(post("/api/v1/admin/prompts/" + v1 + "/activate").with(user("carol", "platform-admins"))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/admin/prompts/" + v2 + "/activate").with(user("carol", "platform-admins"))).andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT version FROM prompt_template WHERE tenant_id = ?::uuid AND active", Integer.class, tenant))
                .containsExactly(2);
        mvc.perform(get("/api/v1/admin/prompts").with(user("carol", "platform-admins")))
                .andExpect(jsonPath("$[*].version", hasItem(1)));
    }

    private RequestPostProcessor user(String name, String group) {
        return jwt().jwt(t -> t.subject("sub-" + name).claim("preferred_username", name).claim("tenant_id", tenant)
                        .claim("groups", List.of(group)))
                .authorities(new KeycloakGroupsAuthoritiesConverter());
    }
}
