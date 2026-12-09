package com.akiip.query.adapter.out.llm;

import com.akiip.query.application.port.out.LlmQuotaExceededException;
import com.akiip.query.application.port.out.LlmRequest;
import com.akiip.query.application.port.out.LlmResult;
import com.akiip.query.application.port.out.LlmUnavailableException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The gateway adapter against a tiny local HTTP server standing in for llm-gateway-service. */
class LlmGatewayAdapterTest {

    private HttpServer server;
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String jsonResponse = "{\"text\":\"Restart the adapter [1].\",\"model\":\"qwen3:4b\",\"promptTokens\":900,\"completionTokens\":12,\"cached\":false}";
    private LlmGatewayAdapter adapter;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/generate", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            boolean sse = "text/event-stream".equals(exchange.getRequestHeaders().getFirst("Accept"));
            String body = sse ? """
                    event:token
                    data:{"text":"Restart "}

                    event:token
                    data:{"text":"the adapter [1]."}

                    event:done
                    data:{"text":"Restart the adapter [1].","model":"qwen3:4b","promptTokens":900,"completionTokens":12,"cached":false}

                    """ : jsonResponse;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        adapter = new LlmGatewayAdapter(JsonMapper.builder().build(),
                "http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(5));
        Jwt jwt = Jwt.withTokenValue("token-of-alice").header("alg", "none").subject("sub-alice").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void stop() {
        server.stop(0);
        SecurityContextHolder.clearContext();
    }

    @Test
    void generate_forwardsTheUsersToken_andMapsTheResult() {
        LlmResult result = adapter.generate(LlmRequest.of("ANSWER", "Rules", "How to fix?", 0.1));

        assertThat(authorization.get()).isEqualTo("Bearer token-of-alice");
        assertThat(requestBody.get()).contains("\"purpose\":\"ANSWER\"", "\"role\":\"USER\"", "\"content\":\"How to fix?\"");
        assertThat(result.text()).isEqualTo("Restart the adapter [1].");
        assertThat(result.promptTokens()).isEqualTo(900);
        assertThat(result.model()).isEqualTo("qwen3:4b");
    }

    @Test
    void stream_passesTokensAndReturnsTheFinalResult() {
        List<String> tokens = new ArrayList<>();
        LlmResult result = adapter.stream(LlmRequest.of("ANSWER", "Rules", "How to fix?", 0.1), tokens::add);

        assertThat(tokens).containsExactly("Restart ", "the adapter [1].");
        assertThat(result.completionTokens()).isEqualTo(12);
    }

    @Test
    void quotaExceeded_becomesLlmQuotaExceededException() {
        status = 429;
        jsonResponse = "{\"type\":\"quota-exceeded\",\"detail\":\"You have used your daily LLM budget of 300000 tokens.\"}";

        assertThatThrownBy(() -> adapter.generate(LlmRequest.of("ANSWER", null, "q", null)))
                .isInstanceOf(LlmQuotaExceededException.class)
                .hasMessage("You have used your daily LLM budget of 300000 tokens.");
    }

    @Test
    void gatewayDown_isLlmUnavailable() {
        server.stop(0);
        assertThatThrownBy(() -> adapter.generate(LlmRequest.of("ANSWER", null, "q", null)))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("not reachable");
    }

    @Test
    void withoutAUserToken_nothingIsSent() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> adapter.generate(LlmRequest.of("ANSWER", null, "q", null)))
                .hasMessageContaining("No user token");
        assertThat(requestBody.get()).isNull();
    }
}
