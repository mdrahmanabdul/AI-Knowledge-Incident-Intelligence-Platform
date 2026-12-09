package com.akiip.toolexecutionservice.adapter.in.web;

import com.akiip.commons.security.KeycloakGroupsAuthoritiesConverter;
import com.akiip.toolexecutionservice.PostgresTestContainerConfig;
import com.akiip.toolexecutionservice.application.ActionService;
import com.akiip.toolexecutionservice.application.McpClient;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Days 25-26 "done when": tiers, confirmation, four-eyes approval, validation, idempotency, expiry, audit chain. */
@SpringBootTest
@Import({PostgresTestContainerConfig.class, ToolApiTest.FakeMcpConfig.class})
class ToolApiTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired FakeMcp mcp;
    @Autowired ActionService actions;

    MockMvc mvc;
    String tenant;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        tenant = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO tenant (id, name, slug) VALUES (?::uuid, 'Tools test', ?)", tenant, "tools-" + tenant);
    }

    @Test
    void tools_areSyncedFromTheMcpServer_withTiersAndGroups() throws Exception {
        mvc.perform(get("/api/v1/tools").with(user("alice", "sre")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == 'cicd.deploy_history')].riskTier").value(0))
                .andExpect(jsonPath("$[?(@.name == 'jira.create_ticket')].riskTier").value(1))
                .andExpect(jsonPath("$[?(@.name == 'k8s.restart_deployment')].riskTier").value(2));
        // bob is not in sre / platform-admins: he only sees read-only tools
        mvc.perform(get("/api/v1/tools").with(user("bob", "payments-team")))
                .andExpect(jsonPath("$[*].name", hasItem("cicd.deploy_history")))
                .andExpect(jsonPath("$[*].name", not(hasItem("k8s.restart_deployment"))));
    }

    @Test
    void tier0_runsAtOnce() throws Exception {
        propose(user("bob", "payments-team"), "cicd.deploy_history", "{\"service\": \"upi-switch-adapter\", \"hours\": 6}", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.result.changes[0].version").value("v2.14.0"))
                .andExpect(jsonPath("$.executedBy").value("bob"));
        assertThat(mcp.calls).contains("cicd.deploy_history by token-of-bob");
    }

    @Test
    void invalidArguments_are400_andNothingIsCalled() throws Exception {
        propose(user("alice", "sre"), "cicd.deploy_history", "{\"hours\": 999, \"rm\": \"-rf\"}", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("'service' is required")))
                .andExpect(jsonPath("$.detail").value(containsString("'rm' is not a parameter")));
    }

    @Test
    void tier1_needsTheRequestersConfirmation() throws Exception {
        String id = id(propose(user("alice", "sre"), "jira.create_ticket", "{\"project\": \"PAY\", \"summary\": \"Fix pool\"}", null)
                .andExpect(jsonPath("$.status").value("PENDING_CONFIRMATION")));
        mvc.perform(post("/api/v1/actions/" + id + "/confirm").with(user("sam", "sre"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/actions/" + id + "/confirm").with(user("alice", "sre")))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test
    void tier2_needsConfirmationAndAnotherPersonsApproval() throws Exception {
        String id = id(propose(user("alice", "sre"), "k8s.restart_deployment",
                "{\"namespace\": \"payments\", \"deployment\": \"upi-switch-adapter\"}", "key-1"));
        mvc.perform(post("/api/v1/actions/" + id + "/confirm").with(user("alice", "sre")))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        assertThat(mcp.calls).noneMatch(c -> c.startsWith("k8s.restart_deployment"));

        mvc.perform(post("/api/v1/actions/" + id + "/approve").with(user("alice", "sre")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(containsString("Four-eyes")));
        mvc.perform(post("/api/v1/actions/" + id + "/approve").with(user("bob", "payments-team")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/actions?status=PENDING_APPROVAL").with(user("sam", "sre")))
                .andExpect(jsonPath("$[*].id", hasItem(id)));

        mvc.perform(post("/api/v1/actions/" + id + "/approve").with(user("sam", "sre"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\": \"go\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.decidedBy").value("sam"))
                .andExpect(jsonPath("$.executedBy").value("sam"));
        assertThat(mcp.calls).contains("k8s.restart_deployment by token-of-sam");

        // same Idempotency-Key again: the same action, nothing new
        propose(user("alice", "sre"), "k8s.restart_deployment",
                "{\"namespace\": \"payments\", \"deployment\": \"upi-switch-adapter\"}", "key-1")
                .andExpect(jsonPath("$.id").value(id));
        mvc.perform(post("/api/v1/actions/" + id + "/approve").with(user("sam", "sre"))).andExpect(status().isConflict());
    }

    @Test
    void pendingActions_canBeRejected_orExpire() throws Exception {
        String rejected = id(propose(user("alice", "sre"), "jira.create_ticket", "{\"project\": \"PAY\", \"summary\": \"x\"}", null));
        mvc.perform(post("/api/v1/actions/" + rejected + "/reject").with(user("sam", "sre")))
                .andExpect(jsonPath("$.status").value("REJECTED"));

        String expiring = id(propose(user("alice", "sre"), "jira.create_ticket", "{\"project\": \"PAY\", \"summary\": \"y\"}", null));
        jdbc.update("UPDATE tool_action SET expires_at = now() - interval '1 minute' WHERE id = ?::uuid", expiring);
        actions.expireOverdue();
        mvc.perform(get("/api/v1/actions/" + expiring).with(user("alice", "sre")))
                .andExpect(jsonPath("$.status").value("EXPIRED"));
    }

    @Test
    void auditChain_isIntact_andAppendOnly() throws Exception {
        propose(user("bob", "payments-team"), "cicd.deploy_history", "{\"service\": \"ledger-writer\"}", null);
        mvc.perform(get("/api/v1/audit").with(user("carol", "platform-admins")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].type", hasItem("ACTION_EXECUTED")))
                .andExpect(jsonPath("$[*].type", hasItem("TOOLS_SYNCED")));
        mvc.perform(get("/api/v1/audit/verify").with(user("carol", "platform-admins")))
                .andExpect(jsonPath("$.intact").value(true));
        mvc.perform(get("/api/v1/audit").with(user("alice", "sre"))).andExpect(status().isForbidden());

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                jdbc.update("UPDATE audit_event SET actor = 'mallory' WHERE tenant_id = ?::uuid", tenant))
                .hasMessageContaining("append-only");
    }

    @Test
    void admins_configureTools_withSafetyRules() throws Exception {
        mvc.perform(get("/api/v1/tools").with(user("alice", "sre")));   // sync
        mvc.perform(patch("/api/v1/tools/k8s.restart_deployment").with(user("carol", "platform-admins"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"riskTier\": 0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("cannot be tier 0")));
        mvc.perform(patch("/api/v1/tools/k8s.restart_deployment").with(user("carol", "platform-admins"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\": false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
        propose(user("alice", "sre"), "k8s.restart_deployment", "{\"namespace\": \"p\", \"deployment\": \"d\"}", null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(containsString("disabled")));
        mvc.perform(patch("/api/v1/tools/k8s.restart_deployment").with(user("alice", "sre"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\": true}"))
                .andExpect(status().isForbidden());
    }

    private ResultActions propose(RequestPostProcessor user, String tool, String arguments, String key) throws Exception {
        var request = post("/api/v1/actions").with(user).contentType(MediaType.APPLICATION_JSON)
                .content("{\"tool\": \"%s\", \"arguments\": %s, \"reason\": \"test\"}".formatted(tool, arguments));
        return mvc.perform(key == null ? request : request.header("Idempotency-Key", key));
    }

    private static String id(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
    }

    private RequestPostProcessor user(String name, String group) {
        return jwt().jwt(t -> t.tokenValue("token-of-" + name).subject("sub-" + name).claim("preferred_username", name)
                        .claim("tenant_id", tenant).claim("groups", List.of(group)))
                .authorities(new KeycloakGroupsAuthoritiesConverter());
    }

    public static class FakeMcp implements McpClient {
        public final List<String> calls = new CopyOnWriteArrayList<>();

        @Override
        public List<ServerTool> listTools(String serverUrl, String token) {
            Map<String, Object> deploySchema = Map.of("type", "object", "additionalProperties", false, "required", List.of("service"),
                    "properties", Map.of("service", Map.of("type", "string"), "hours", Map.of("type", "integer", "minimum", 1, "maximum", 168)));
            Map<String, Object> restartSchema = Map.of("type", "object", "additionalProperties", false,
                    "required", List.of("namespace", "deployment"),
                    "properties", Map.of("namespace", Map.of("type", "string"), "deployment", Map.of("type", "string")));
            Map<String, Object> ticketSchema = Map.of("type", "object", "required", List.of("project", "summary"),
                    "properties", Map.of("project", Map.of("type", "string"), "summary", Map.of("type", "string")));
            return List.of(new ServerTool("cicd.deploy_history", "Deploys", "d", deploySchema, true, false),
                    new ServerTool("k8s.restart_deployment", "Restart", "r", restartSchema, false, true),
                    new ServerTool("jira.create_ticket", "Ticket", "t", ticketSchema, false, false));
        }

        @Override
        public CallResult call(String serverUrl, String token, String tool, Map<String, Object> arguments) {
            calls.add(tool + " by " + token);
            return new CallResult(tool + " ok", tool.equals("cicd.deploy_history")
                    ? Map.of("changes", List.of(Map.of("version", "v2.14.0"))) : Map.of("ok", true), false);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeMcpConfig {
        @Bean
        @Primary
        FakeMcp fakeMcp() {
            return new FakeMcp();
        }
    }
}
