package com.akiip.toolexecutionservice.adapter.out.mcp;

import com.akiip.toolexecutionservice.application.McpClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * {@link McpClient}: JSON-RPC 2.0 over HTTP POST (MCP "Streamable HTTP" with JSON answers). Before listing tools it
 * runs the MCP handshake (initialize + notifications/initialized) and keeps the Mcp-Session-Id per server.
 */
@Component
class HttpMcpClient implements McpClient {

    static final String PROTOCOL_VERSION = "2025-06-18";
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json;
    private final AtomicLong ids = new AtomicLong();
    private final Map<String, String> sessions = new ConcurrentHashMap<>();

    HttpMcpClient(JsonMapper json) {
        this.json = json;
    }

    @Override
    public List<ServerTool> listTools(String serverUrl, String token) {
        initialize(serverUrl, token);
        JsonNode result = rpc(serverUrl, token, "tools/list", Map.of());
        List<ServerTool> tools = new ArrayList<>();
        for (JsonNode t : result.path("tools")) {
            tools.add(new ServerTool(t.get("name").asString(), t.path("title").asString(null),
                    t.path("description").asString(""), json.convertValue(t.path("inputSchema"), MAP),
                    t.path("annotations").path("readOnlyHint").asBoolean(false),
                    t.path("annotations").path("destructiveHint").asBoolean(true)));
        }
        return tools;
    }

    @Override
    public CallResult call(String serverUrl, String token, String tool, Map<String, Object> arguments) {
        JsonNode result = rpc(serverUrl, token, "tools/call", Map.of("name", tool, "arguments", arguments));
        StringBuilder text = new StringBuilder();
        for (JsonNode content : result.path("content")) {
            if ("text".equals(content.path("type").asString())) {
                text.append(content.path("text").asString()).append('\n');
            }
        }
        Map<String, Object> structured = result.path("structuredContent").isObject()
                ? json.convertValue(result.get("structuredContent"), MAP) : Map.of();
        return new CallResult(text.toString().strip(), structured, result.path("isError").asBoolean(false));
    }

    private void initialize(String serverUrl, String token) {
        rpc(serverUrl, token, "initialize", Map.of("protocolVersion", PROTOCOL_VERSION, "capabilities", Map.of(),
                "clientInfo", Map.of("name", "akiip-tool-execution-service", "version", "0.1.0")));
        notifyInitialized(serverUrl, token);
    }

    private JsonNode rpc(String serverUrl, String token, String method, Map<String, Object> params) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("id", ids.incrementAndGet());
        request.put("method", method);
        request.put("params", params);
        HttpResponse<String> response = send(serverUrl, token, request);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("MCP server " + serverUrl + " answered " + response.statusCode() + " to " + method);
        }
        response.headers().firstValue("Mcp-Session-Id").ifPresent(id -> sessions.put(serverUrl, id));
        JsonNode body = json.readTree(response.body());
        if (body.has("error")) {
            throw new IllegalArgumentException("MCP " + method + " failed: " + body.get("error").path("message").asString());
        }
        return body.path("result");
    }

    private void notifyInitialized(String serverUrl, String token) {
        send(serverUrl, token, Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
    }

    private HttpResponse<String> send(String serverUrl, String token, Map<String, Object> body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(serverUrl)).timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream").header("MCP-Protocol-Version", PROTOCOL_VERSION)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        String session = sessions.get(serverUrl);
        if (session != null) {
            request.header("Mcp-Session-Id", session);
        }
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException("MCP server " + serverUrl + " is not reachable (" + e.getClass().getSimpleName() + ")", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }
}
