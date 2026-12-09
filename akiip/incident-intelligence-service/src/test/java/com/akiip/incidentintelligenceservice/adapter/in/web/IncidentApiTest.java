package com.akiip.incidentintelligenceservice.adapter.in.web;

import com.akiip.incidentintelligenceservice.FakeKnowledgeConfig;
import com.akiip.incidentintelligenceservice.FakeKnowledgeConfig.FakeKnowledge;
import com.akiip.incidentintelligenceservice.PostgresTestContainerConfig;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Days 21-23 "done when": alerts open and resolve incidents, similar incidents, briefings, postmortems, trends. */
@SpringBootTest(properties = {"akiip.incidents.auto-briefing=false", "management.health.db.enabled=false"})
@Import({PostgresTestContainerConfig.class, FakeKnowledgeConfig.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IncidentApiTest {

    static final String TENANT = "00000000-0000-0000-0000-000000000001";   // the webhook tenant (dev seed)

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired FakeKnowledge knowledge;

    MockMvc mvc;

    @BeforeAll
    void cleanTenant() {
        jdbc.update("DELETE FROM incident WHERE tenant_id = ?::uuid", TENANT);
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        knowledge.llmDown = false;
    }

    private static String alert(String status, String fingerprint, String alertName) {
        return """
                {"version": "4", "status": "%1$s", "receiver": "akiip", "alerts": [{
                  "status": "%1$s", "fingerprint": "%2$s",
                  "labels": {"alertname": "%3$s", "severity": "page", "service": "upi-switch-adapter"},
                  "annotations": {"summary": "More than 2%% of UPI switch requests time out",
                                  "description": "Gateway logs ERR-1042 and issuer response code U30"},
                  "startsAt": "2026-12-09T09:55:00Z", "endsAt": "2026-12-09T10:30:00Z"}]}""".formatted(status, fingerprint, alertName);
    }

    private ResultActions webhook(String token, String body) throws Exception {
        var request = post("/api/v1/webhooks/alertmanager").contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) {
            request = request.header("X-AKIIP-Webhook-Token", token);
        }
        return mvc.perform(request);
    }

    @Test
    void webhook_withoutTheSecret_is401() throws Exception {
        webhook(null, alert("firing", "fp-x", "UpiSwitchTimeoutHigh")).andExpect(status().isUnauthorized());
        webhook("wrong", alert("firing", "fp-x", "UpiSwitchTimeoutHigh")).andExpect(status().isUnauthorized());
    }

    @Test
    void firingAlert_opensOneIncident_repeatsChangeNothing_resolvedClosesIt() throws Exception {
        String fingerprint = "fp-" + UUID.randomUUID();
        String body = webhook("dev-webhook-token-change-me", alert("firing", fingerprint, "UpiSwitchTimeoutHigh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.opened", hasSize(1)))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.opened[0]");

        webhook("dev-webhook-token-change-me", alert("firing", fingerprint, "UpiSwitchTimeoutHigh"))
                .andExpect(jsonPath("$.opened", hasSize(0)))
                .andExpect(jsonPath("$.unchanged").value(1));

        mvc.perform(get("/api/v1/incidents/" + id).with(user("alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TRIGGERED"))
                .andExpect(jsonPath("$.severity").value("SEV2"))
                .andExpect(jsonPath("$.service").value("upi-switch-adapter"))
                .andExpect(jsonPath("$.alertName").value("UpiSwitchTimeoutHigh"))
                .andExpect(jsonPath("$.errorSignatures", hasItem("ERR-1042")))
                .andExpect(jsonPath("$.errorSignatures", hasItem("U30")));

        webhook("dev-webhook-token-change-me", alert("resolved", fingerprint, "UpiSwitchTimeoutHigh"))
                .andExpect(jsonPath("$.resolved", hasSize(1)));
        mvc.perform(get("/api/v1/incidents/" + id).with(user("alice")))
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolvedAt").value("2026-12-09T10:30:00Z"));
        mvc.perform(get("/api/v1/incidents/" + id + "/timeline").with(user("alice")))
                .andExpect(jsonPath("$[*].type", org.hamcrest.Matchers.contains("ALERT_FIRING", "ALERT_RESOLVED")));
    }

    @Test
    void manualIncident_lifecycle_setsTimestamps_andTimeline() throws Exception {
        String id = create("Ledger writes slow", "ledger-writer");
        mvc.perform(patch("/api/v1/incidents/" + id).with(user("alice")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"acknowledged\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgedAt").value(notNullValue()));
        mvc.perform(patch("/api/v1/incidents/" + id).with(user("alice")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"RESOLVED\", \"rootCause\": \"Autovacuum fell behind\", \"rootCauseCategory\": \"CAPACITY\", \"resolution\": \"Manual VACUUM\"}"))
                .andExpect(jsonPath("$.resolvedAt").value(notNullValue()))
                .andExpect(jsonPath("$.rootCauseCategory").value("CAPACITY"));
        mvc.perform(post("/api/v1/incidents/" + id + "/notes").with(user("alice")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\": \"Backfill paused\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/incidents/" + id + "/timeline").with(user("alice")))
                .andExpect(jsonPath("$[*].message", hasItem("Status TRIGGERED -> ACKNOWLEDGED")))
                .andExpect(jsonPath("$[*].message", hasItem("Backfill paused")));
        mvc.perform(patch("/api/v1/incidents/" + id).with(user("alice")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FIXED\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void similar_findsThePastIncidentWithTheSameAlert_andDocuments() throws Exception {
        String past = create("UPI timeouts after config change", "upi-switch-adapter");
        jdbc.update("UPDATE incident SET alert_name = 'UpiSwitchTimeoutHigh', status = 'RESOLVED', resolved_at = now(), "
                + "root_cause = 'TLS session cache size 0', resolution = 'Rolled back the config', "
                + "error_signatures = '{ERR-1042}' WHERE id = ?::uuid", past);
        String fingerprint = "fp-" + UUID.randomUUID();
        String opened = JsonPath.read(webhook("dev-webhook-token-change-me", alert("firing", fingerprint, "UpiSwitchTimeoutHigh"))
                .andReturn().getResponse().getContentAsString(), "$.opened[0]");

        String similar = mvc.perform(get("/api/v1/incidents/" + opened + "/similar?limit=20").with(user("alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[0].title").value("postmortem-2026-03-switch-outage"))
                .andReturn().getResponse().getContentAsString();
        // other tests of this class also open UpiSwitchTimeoutHigh incidents, so check the past one by id
        List<List<String>> reasons = JsonPath.read(similar, "$.incidents[?(@.incident.id == '" + past + "')].reasons");
        assertThat(reasons).singleElement().asList()
                .contains("same alert UpiSwitchTimeoutHigh", "same service upi-switch-adapter", "shared error ERR-1042");
        assertThat(knowledge.tokens).contains("token-of-alice");   // the user's token was forwarded

        mvc.perform(post("/api/v1/incidents/similar").with(user("alice")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\": \"customers report ERR-1042 on UPI collect\"}"))
                .andExpect(jsonPath("$.incidents[*].incident.id", hasItem(past)));
    }

    @Test
    void briefing_citesRunbookIncidentsAndChanges_andSurvivesAnLlmOutage() throws Exception {
        String id = JsonPath.read(webhook("dev-webhook-token-change-me", alert("firing", "fp-" + UUID.randomUUID(), "UpiSwitchTimeoutHigh"))
                .andReturn().getResponse().getContentAsString(), "$.opened[0]");

        mvc.perform(post("/api/v1/incidents/" + id + "/briefing").with(user("alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("UPI switch runbook [1]")))
                .andExpect(jsonPath("$.content").value(org.hamcrest.Matchers.not(containsString("[9]"))))
                .andExpect(jsonPath("$.sources[0].kind").value("RUNBOOK"))
                .andExpect(jsonPath("$.sources[*].kind", hasItem("CHANGES")))
                .andExpect(jsonPath("$.recentChanges[0].version").value("v2.14.0"));
        assertThat(knowledge.prompts.getLast()).contains("Alert: UpiSwitchTimeoutHigh", "raise switch.pool.max");

        knowledge.llmDown = true;
        mvc.perform(post("/api/v1/incidents/" + id + "/briefing").with(user("alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("## Likely runbook")))
                .andExpect(jsonPath("$.warnings[0]").value(containsString("language model was not available")));
        mvc.perform(get("/api/v1/incidents/" + id + "/briefing").with(user("alice")))
                .andExpect(jsonPath("$.warnings", hasSize(1)));
    }

    @Test
    void postmortemDraft_canBePublishedToTheKnowledgeBase() throws Exception {
        String id = create("Refund duplicates", "refund-api");
        mvc.perform(post("/api/v1/incidents/" + id + "/postmortem-draft?publish=true").with(user("alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("# Postmortem")))
                .andExpect(jsonPath("$.publishedDocumentId").value(notNullValue()));
        assertThat(knowledge.published.getLast()).startsWith("postmortem-").endsWith(".md|POSTMORTEM");
    }

    @Test
    void trends_countIncidents() throws Exception {
        create("Trend sample", "ledger-writer");
        mvc.perform(get("/api/v1/analytics/incidents/trends?days=30").with(user("alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.incidents").value(notNullValue()))
                .andExpect(jsonPath("$.byService[*].service", hasItem("ledger-writer")));
    }

    @Test
    void otherTenant_cannotSeeTheIncident() throws Exception {
        String id = create("Private", "svc");
        mvc.perform(get("/api/v1/incidents/" + id).with(jwt().jwt(t -> t.subject("sub-x")
                        .claim("preferred_username", "x").claim("tenant_id", UUID.randomUUID().toString()))))
                .andExpect(status().isNotFound());
    }

    private String create(String title, String service) throws Exception {
        String body = mvc.perform(post("/api/v1/incidents").with(user("alice")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \"%s\", \"service\": \"%s\", \"severity\": \"SEV3\"}".formatted(title, service)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private static RequestPostProcessor user(String name) {
        return jwt().jwt(t -> t.tokenValue("token-of-" + name).subject("sub-" + name).claim("preferred_username", name)
                .claim("tenant_id", TENANT).claim("groups", List.of("sre")));
    }
}
