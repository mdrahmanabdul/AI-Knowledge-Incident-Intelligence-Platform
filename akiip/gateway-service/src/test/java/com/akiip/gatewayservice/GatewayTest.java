package com.akiip.gatewayservice;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Day 27 "done when": routing, JWT at the edge, rate limits, request ids, streaming, internal APIs hidden. */
@SpringBootTest(properties = {"akiip.edge.llm-requests-per-minute=2", "akiip.edge.web-app-dir="})
class GatewayTest {

    static final HttpServer upstream;
    static final List<String> seen = new CopyOnWriteArrayList<>();
    static final Map<String, String> headers = new ConcurrentHashMap<>();

    static {
        try {
            upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        upstream.createContext("/", exchange -> {
            String path = exchange.getRequestURI().toString();
            seen.add(exchange.getRequestMethod() + " " + path);
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.getFirst()));
            byte[] requestBody = exchange.getRequestBody().readAllBytes();
            String body;
            if (path.contains("/messages")) {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                body = "event:token\ndata:{\"text\":\"Hi\"}\n\nevent:done\ndata:{}\n\n";
            } else {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                body = "{\"echo\":\"" + exchange.getRequestMethod() + " " + path + "\",\"bytes\":" + requestBody.length + "}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(path.contains("teapot") ? 418 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        upstream.start();
    }

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + upstream.getAddress().getPort();
        for (String service : List.of("query", "ingestion", "incidents", "tools", "llm-gateway")) {
            registry.add("akiip.edge." + service, () -> url);
        }
        registry.add("akiip.edge.admin", () -> "http://127.0.0.1:1");   // nothing listens: "service down"
    }

    @AfterAll
    static void stop() {
        upstream.stop(0);
    }

    @Autowired WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void forwardsToTheRightService_withTheTokenAndARequestId() throws Exception {
        // (jwt() puts the user in the security context without an Authorization header; headers are copied generically)
        mvc.perform(post("/api/v1/search?debug=1").with(user("alice")).header("Idempotency-Key", "k-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"ERR-1042\"}"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Request-Id"))
                .andExpect(header().exists("RateLimit-Remaining"))
                .andExpect(jsonPath("$.echo").value("POST /api/v1/search?debug=1"))
                .andExpect(jsonPath("$.bytes").value(20));   // the body arrived whole
        assertThat(headers.get("idempotency-key")).isEqualTo("k-1");
        assertThat(headers).containsKeys("x-request-id", "x-forwarded-for");
    }

    @Test
    void withoutAToken_theEdgeAnswers401_andNothingIsForwarded() throws Exception {
        seen.clear();
        mvc.perform(get("/api/v1/incidents")).andExpect(status().isUnauthorized());
        assertThat(seen).isEmpty();
    }

    @Test
    void alertmanagerWebhook_isPublicAtTheEdge() throws Exception {
        mvc.perform(post("/api/v1/webhooks/alertmanager").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
    }

    @Test
    void internalApis_andUnknownPaths_areNotRouted() throws Exception {
        mvc.perform(post("/internal/v1/generate").with(user("alice"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/unknown").with(user("alice"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/usage/me").with(user("alice")))
                .andExpect(jsonPath("$.echo").value("GET /internal/v1/usage/me"));
    }

    @Test
    void llmCalls_haveTheirOwnRateLimit() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/query").with(user("bob")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/v1/query").with(user("bob")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.detail").value(containsString("at most 2 per minute")));
        mvc.perform(get("/api/v1/incidents").with(user("bob"))).andExpect(status().isOk());   // other calls still fine
    }

    @Test
    void streamedAnswers_passThrough() throws Exception {
        mvc.perform(post("/api/v1/conversations/42/messages").with(user("carol")).accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/event-stream")))
                .andExpect(content().string(containsString("event:token")));
    }

    @Test
    void statusCodesPassThrough_andDownServicesAre503() throws Exception {
        mvc.perform(get("/api/v1/documents/teapot").with(user("dave"))).andExpect(status().isIAmATeapot());
        mvc.perform(get("/api/v1/admin/usage").with(user("carol")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value(containsString("admin is not reachable")));
    }

    private static RequestPostProcessor user(String name) {
        return jwt().jwt(t -> t.subject("sub-" + name).claim("preferred_username", name)
                .claim("tenant_id", "00000000-0000-0000-0000-000000000001"));
    }
}
