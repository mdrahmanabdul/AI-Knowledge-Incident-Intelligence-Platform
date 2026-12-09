package com.akiip.llmgatewayservice.adapter.in.web;

import com.akiip.llmgatewayservice.PostgresTestContainerConfig;
import com.akiip.llmgatewayservice.application.ModelClient;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Day 20 "done when": the gateway answers, logs usage, caches, streams and enforces quotas. Real PostgreSQL. */
@SpringBootTest(properties = "akiip.gateway.user-daily-tokens=1000")
@Import({PostgresTestContainerConfig.class, GatewayApiTest.FakeModelConfig.class})
class GatewayApiTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;

    MockMvc mvc;
    final String tenant = UUID.randomUUID().toString();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private static final String BODY = """
            {"purpose": "REWRITE", "system": "Rewrite.", "messages": [{"role": "USER", "content": "and then?"}]}""";

    @Test
    void generate_logsUsage_andCachesDeterministicRoutes() throws Exception {
        mvc.perform(post("/internal/v1/generate").with(user("alice")).accept(MediaType.APPLICATION_JSON)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("fake answer"))
                .andExpect(jsonPath("$.route").value("REWRITE"))
                .andExpect(jsonPath("$.cached").value(false));
        mvc.perform(post("/internal/v1/generate").with(user("alice")).accept(MediaType.APPLICATION_JSON)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cached").value(true));

        List<String> statuses = jdbc.queryForList("SELECT status FROM llm_usage WHERE tenant_id = ?::uuid ORDER BY id",
                String.class, tenant);
        assertThat(statuses).containsExactly("OK", "CACHED");
    }

    @Test
    void quotaUsedUp_is429WithRetryAfter() throws Exception {
        jdbc.update("""
                INSERT INTO llm_usage (tenant_id, user_subject, purpose, model, prompt_tokens, completion_tokens, status, latency_ms)
                VALUES (?::uuid, 'sub-bob', 'ANSWER', 'qwen3:4b', 900, 200, 'OK', 10)""", tenant);
        mvc.perform(post("/internal/v1/generate").with(user("bob")).accept(MediaType.APPLICATION_JSON)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.detail").value(containsString("daily LLM budget")));
        mvc.perform(get("/internal/v1/usage/me").with(user("bob")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userTokens").value(1100))
                .andExpect(jsonPath("$.userDailyLimit").value(1000));
    }

    @Test
    void streaming_sendsTokensThenDone() throws Exception {
        MvcResult result = mvc.perform(post("/internal/v1/generate").with(user("carol")).accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\": \"ANSWER\", \"messages\": [{\"role\": \"USER\", \"content\": \"hi\"}]}"))
                .andExpect(request().asyncStarted()).andReturn();
        result.getAsyncResult(10_000);
        String stream = result.getResponse().getContentAsString();
        assertThat(stream).contains("event:token", "event:done", "\"route\":\"ANSWER\"");
    }

    @Test
    void withoutToken_is401() throws Exception {
        mvc.perform(post("/internal/v1/generate").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
    }

    private RequestPostProcessor user(String name) {
        return jwt().jwt(t -> t.subject("sub-" + name).claim("preferred_username", name).claim("tenant_id", tenant));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeModelConfig {
        @Bean
        @Primary
        ModelClient fakeModelClient() {
            return new ModelClient() {
                @Override
                public ModelResponse call(ModelCall call) {
                    return new ModelResponse("fake answer", call.model(), 40, 5);
                }

                @Override
                public ModelResponse stream(ModelCall call, Consumer<String> onToken) {
                    onToken.accept("fake ");
                    onToken.accept("answer");
                    return new ModelResponse("fake answer", call.model(), 40, 5);
                }
            };
        }
    }
}
