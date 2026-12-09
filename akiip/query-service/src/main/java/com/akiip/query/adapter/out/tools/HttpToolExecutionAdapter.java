package com.akiip.query.adapter.out.tools;

import com.akiip.commons.security.BearerToken;
import com.akiip.query.application.port.out.ToolExecutionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** {@link ToolExecutionPort} over HTTP (tool-execution-service, port 8085), forwarding the user's token. */
@Component
class HttpToolExecutionAdapter implements ToolExecutionPort {

    private static final Logger log = LoggerFactory.getLogger(HttpToolExecutionAdapter.class);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final JsonMapper json;
    private final String baseUrl;

    HttpToolExecutionAdapter(JsonMapper json, @Value("${akiip.tools.service-url:}") String baseUrl) {
        this.json = json;
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/$", "");
    }

    @Override
    public List<ToolInfo> tools() {
        if (baseUrl.isBlank()) {
            return List.of();
        }
        try {
            HttpResponse<String> response = http.send(request("/api/v1/tools").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("Tool list unavailable: HTTP {}", response.statusCode());
                return List.of();
            }
            List<ToolInfo> tools = new ArrayList<>();
            for (JsonNode t : json.readTree(response.body())) {
                tools.add(new ToolInfo(t.get("name").asString(), t.path("title").asString(""),
                        t.path("description").asString(""), t.path("riskTier").asInt(2),
                        json.convertValue(t.path("inputSchema"), MAP)));
            }
            return tools;
        } catch (Exception e) {
            log.warn("Tool service not reachable at {}: {}", baseUrl, e.toString());
            return List.of();
        }
    }

    @Override
    public ActionResult propose(String tool, Map<String, Object> arguments, String reason, UUID conversationId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tool", tool);
        body.put("arguments", arguments);
        body.put("reason", reason);
        body.put("conversationId", conversationId);
        try {
            HttpResponse<String> response = http.send(request("/api/v1/actions")
                    .header("Content-Type", "application/json").header("Idempotency-Key", UUID.randomUUID().toString())
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                    HttpResponse.BodyHandlers.ofString());
            JsonNode a = json.readTree(response.body());
            if (response.statusCode() != 200) {
                return new ActionResult(null, tool, arguments, -1, "FAILED", null, a.path("detail").asString("HTTP " + response.statusCode()));
            }
            return new ActionResult(UUID.fromString(a.get("id").asString()), tool, arguments, a.path("riskTier").asInt(),
                    a.path("status").asString(), a.path("resultText").asString(null), a.path("error").asString(null));
        } catch (Exception e) {
            return new ActionResult(null, tool, arguments, -1, "FAILED", null, "Tool service not reachable: " + e.getMessage());
        }
    }

    private HttpRequest.Builder request(String path) {
        String token = BearerToken.current().orElseThrow(() -> new IllegalStateException("No user token for the tool service"));
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + token).header("Accept", "application/json");
    }
}
