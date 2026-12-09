package com.akiip.mcp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Day 24 "done when": the MCP server speaks JSON-RPC: initialize, tools/list with annotations, tools/call. */
@SpringBootTest
class McpServerTest {

    @Autowired WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private ResultActions rpc(String json) throws Exception {
        return mvc.perform(post("/mcp").with(jwt().jwt(t -> t.subject("sub-alice").claim("preferred_username", "alice")
                        .claim("tenant_id", "00000000-0000-0000-0000-000000000001")))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void initialize_negotiatesTheProtocolVersion_andGivesASession() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}")
                .andExpect(status().isOk())
                .andExpect(header().exists("Mcp-Session-Id"))
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-03-26"))
                .andExpect(jsonPath("$.result.capabilities.tools").exists());
        rpc("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").andExpect(status().isAccepted());
    }

    @Test
    void toolsList_hasReadOnlyAndDestructiveAnnotations() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}")
                .andExpect(jsonPath("$.result.tools[*].name", hasItems("prometheus.query", "cicd.deploy_history",
                        "k8s.get_pods", "k8s.restart_deployment", "jira.create_ticket")))
                .andExpect(jsonPath("$.result.tools[?(@.name == 'k8s.restart_deployment')].annotations.destructiveHint").value(true))
                .andExpect(jsonPath("$.result.tools[?(@.name == 'prometheus.query')].annotations.readOnlyHint").value(true));
    }

    @Test
    void toolsCall_returnsTextAndStructuredContent() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"cicd.deploy_history\",\"arguments\":{\"service\":\"upi-switch-adapter\",\"hours\":6}}}")
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("v2.14.0")))
                .andExpect(jsonPath("$.result.structuredContent.changes[0].version").value("v2.14.0"));
        rpc("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"nope\"}}")
                .andExpect(jsonPath("$.error.code").value(-32602));
        rpc("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"resources/list\"}")
                .andExpect(jsonPath("$.error.code").value(-32601));
    }

    @Test
    void withoutToken_is401() throws Exception {
        mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON).content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                .andExpect(status().isUnauthorized());
    }
}
