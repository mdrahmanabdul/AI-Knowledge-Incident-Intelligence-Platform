package com.akiip.query.adapter.out.llm;

import com.akiip.commons.security.BearerToken;
import com.akiip.query.application.port.out.LlmMessage;
import com.akiip.query.application.port.out.LlmPort;
import com.akiip.query.application.port.out.LlmQuotaExceededException;
import com.akiip.query.application.port.out.LlmRequest;
import com.akiip.query.application.port.out.LlmResult;
import com.akiip.query.application.port.out.LlmUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * ADAPTER (Day 20): {@link LlmPort} through llm-gateway-service instead of Ollama directly. The gateway picks the
 * model for the purpose, enforces quotas, logs usage and caches; this adapter only forwards the request with the
 * user's token. Active with {@code akiip.llm.mode=gateway}.
 */
@Component
@ConditionalOnProperty(name = "akiip.llm.mode", havingValue = "gateway")
class LlmGatewayAdapter implements LlmPort {

    private final HttpClient http;
    private final JsonMapper json;
    private final URI generateUri;
    private final Duration timeout;

    LlmGatewayAdapter(JsonMapper json, @Value("${akiip.llm.gateway-url:http://localhost:8083}") String gatewayUrl,
                      @Value("${akiip.llm.timeout:120s}") Duration timeout) {
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        this.json = json;
        this.generateUri = URI.create(gatewayUrl.replaceAll("/$", "") + "/internal/v1/generate");
        this.timeout = timeout;
    }

    @Override
    public String ask(String question) {
        return generate(LlmRequest.of("DEV", SpringAiLlmAdapter.SYSTEM_PROMPT, question, null)).text();
    }

    @Override
    public LlmResult generate(LlmRequest request) {
        HttpResponse<String> response = send(request, "application/json", HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw failure(response.statusCode(), response.body());
        }
        return result(json.readTree(response.body()));
    }

    @Override
    public LlmResult stream(LlmRequest request, Consumer<String> onToken) {
        HttpResponse<Stream<String>> response = send(request, "text/event-stream", HttpResponse.BodyHandlers.ofLines());
        try (Stream<String> lines = response.body()) {
            if (response.statusCode() != 200) {
                throw failure(response.statusCode(), String.join("\n", lines.toList()));
            }
            String event = null;
            Iterator<String> iterator = lines.iterator();
            while (iterator.hasNext()) {
                String line = iterator.next();
                if (line.startsWith("event:")) {
                    event = line.substring(6).strip();
                } else if (line.startsWith("data:") && event != null) {
                    JsonNode data = json.readTree(line.substring(5));
                    switch (event) {
                        case "token" -> onToken.accept(data.get("text").asString());
                        case "done" -> {
                            return result(data);
                        }
                        case "error" -> throw failure(data.path("status").asInt(503), data.path("detail").asString());
                        default -> { }
                    }
                }
            }
        }
        throw new LlmUnavailableException("The LLM gateway closed the stream without an answer.");
    }

    private <T> HttpResponse<T> send(LlmRequest request, String accept, HttpResponse.BodyHandler<T> handler) {
        String token = BearerToken.current().orElseThrow(() ->
                new LlmUnavailableException("No user token to forward to the LLM gateway."));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("purpose", request.purpose());
        body.put("system", request.system());
        body.put("messages", request.messages().stream()
                .map(m -> Map.of("role", m.role() == LlmMessage.Role.USER ? "USER" : "ASSISTANT", "content", m.content()))
                .toList());
        body.put("temperature", request.temperature());
        body.put("maxTokens", request.maxTokens());
        try {
            return http.send(HttpRequest.newBuilder(generateUri).timeout(timeout)
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .header("Accept", accept)
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), handler);
        } catch (IOException e) {
            throw new LlmUnavailableException("The LLM gateway is not reachable at " + generateUri + ": " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException("Interrupted while waiting for the LLM gateway", e);
        }
    }

    private LlmResult result(JsonNode body) {
        return new LlmResult(body.path("text").asString(), body.path("model").asString(null),
                body.path("promptTokens").isNumber() ? body.get("promptTokens").asInt() : null,
                body.path("completionTokens").isNumber() ? body.get("completionTokens").asInt() : null,
                body.path("cached").asBoolean(false));
    }

    private static LlmUnavailableException failure(int status, String detail) {
        String message = detail == null || detail.isBlank() ? "HTTP " + status : detail;
        if (status == 429) {
            return new LlmQuotaExceededException(extractDetail(message));
        }
        return new LlmUnavailableException("The LLM gateway answered " + status + ": " + extractDetail(message));
    }

    private static String extractDetail(String body) {
        int i = body.indexOf("\"detail\"");
        if (i < 0) {
            return body.length() > 300 ? body.substring(0, 300) : body;
        }
        int start = body.indexOf('"', body.indexOf(':', i) + 1) + 1;
        int end = body.indexOf('"', start);
        return start > 0 && end > start ? body.substring(start, end) : body;
    }
}
