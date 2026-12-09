package com.akiip.incidentintelligenceservice.adapter.out.http;

import com.akiip.incidentintelligenceservice.application.IncidentProperties;
import com.akiip.incidentintelligenceservice.application.KnowledgeClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@link KnowledgeClient} over HTTP with a bearer token: query-service (search, chunk context), llm-gateway-service
 * (generation), tool-execution-service (recent deploys, Day 25) and ingestion-service (publishing postmortems).
 */
@Component
class HttpKnowledgeClient implements KnowledgeClient {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json;
    private final IncidentProperties properties;

    HttpKnowledgeClient(JsonMapper json, IncidentProperties properties) {
        this.json = json;
        this.properties = properties;
    }

    @Override
    public List<Hit> search(String token, String query, List<String> docTypes, int limit) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query);
        body.put("docTypes", docTypes);
        body.put("limit", limit);
        JsonNode response = postJson(properties.queryServiceUrl() + "/api/v1/search", token, body, Duration.ofSeconds(30));
        List<Hit> hits = new ArrayList<>();
        for (JsonNode r : response.path("results")) {
            hits.add(new Hit(UUID.fromString(r.get("chunkId").asString()), UUID.fromString(r.get("documentId").asString()),
                    r.path("title").asString(), r.path("docType").asString(), r.path("sectionPath").asString(null),
                    r.path("snippet").asString(""), r.path("rerankScore").isNumber() ? r.get("rerankScore").asDouble() : null));
        }
        return hits;
    }

    @Override
    public String chunkContext(String token, UUID chunkId) {
        JsonNode chunk = get(properties.queryServiceUrl() + "/api/v1/chunks/" + chunkId, token);
        String parent = chunk.path("parentContent").asString(null);
        return parent != null && !parent.isBlank() ? parent : chunk.path("content").asString("");
    }

    @Override
    public Generated generate(String token, String purpose, String system, String user, double temperature, int maxTokens) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("purpose", purpose);
        body.put("system", system);
        body.put("messages", List.of(Map.of("role", "USER", "content", user)));
        body.put("temperature", temperature);
        body.put("maxTokens", maxTokens);
        JsonNode response = postJson(properties.llmGatewayUrl() + "/internal/v1/generate", token, body, Duration.ofMinutes(3));
        return new Generated(response.path("text").asString(""), response.path("model").asString(null));
    }

    @Override
    public List<Change> recentChanges(String token, String service, int hours) {
        if (properties.toolServiceUrl() == null || properties.toolServiceUrl().isBlank()) {
            return List.of();
        }
        Map<String, Object> body = Map.of("tool", "cicd.deploy_history",
                "arguments", Map.of("service", service, "hours", hours),
                "reason", "Incident briefing: recent changes of " + service);
        JsonNode response = postJson(properties.toolServiceUrl() + "/api/v1/actions", token, body, Duration.ofSeconds(30));
        if (!"SUCCEEDED".equals(response.path("status").asString())) {
            throw new IllegalStateException("deploy history tool returned " + response.path("status").asString()
                    + ": " + response.path("error").asString(""));
        }
        List<Change> changes = new ArrayList<>();
        for (JsonNode c : response.path("result").path("changes")) {
            changes.add(new Change(c.path("service").asString(service), c.path("version").asString(""),
                    c.path("kind").asString("DEPLOY"), c.path("author").asString(""), c.path("at").asString(""),
                    c.path("description").asString("")));
        }
        return changes;
    }

    @Override
    public UUID publishDocument(String token, String filename, String title, String docType, String markdown) {
        String boundary = "akiip-" + UUID.randomUUID();
        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> field : Map.of("docType", docType, "title", title).entrySet()) {
            form.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(field.getKey())
                    .append("\"\r\n\r\n").append(field.getValue()).append("\r\n");
        }
        form.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"file\"; filename=\"")
                .append(filename).append("\"\r\nContent-Type: text/markdown\r\n\r\n").append(markdown).append("\r\n--")
                .append(boundary).append("--\r\n");
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.ingestionServiceUrl() + "/api/v1/documents"))
                .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8)).build();
        JsonNode response = send(request);
        return UUID.fromString(response.get("documentId").asString());
    }

    private JsonNode postJson(String url, String token, Object body, Duration timeout) {
        return send(HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build());
    }

    private JsonNode get(String url, String token) {
        return send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token).header("Accept", "application/json").GET().build());
    }

    private JsonNode send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException(request.uri().getPath() + " returned " + response.statusCode() + ": "
                        + json.readTree(response.body()).path("detail").asString(response.body()));
            }
            return json.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException(request.uri().getHost() + ":" + request.uri().getPort() + " is not reachable ("
                    + e.getClass().getSimpleName() + ")", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }
}
