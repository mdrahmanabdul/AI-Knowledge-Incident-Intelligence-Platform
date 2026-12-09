package com.akiip.mcp;

import com.akiip.commons.security.CurrentUser;
import com.akiip.mcp.tools.McpTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The MCP endpoint (Day 24): JSON-RPC 2.0 over HTTP POST ("Streamable HTTP" transport, answering with plain JSON;
 * this server never needs to push, so it offers no SSE stream). Methods: initialize, notifications/initialized,
 * ping, tools/list, tools/call. Every call needs a valid AKIIP token: tool-execution-service forwards the user's.
 * Spec: https://modelcontextprotocol.io/specification
 */
@RestController
class McpController {

    private static final Logger log = LoggerFactory.getLogger(McpController.class);
    static final List<String> PROTOCOL_VERSIONS = List.of("2025-06-18", "2025-03-26", "2024-11-05");

    private final Map<String, McpTool> tools = new LinkedHashMap<>();

    McpController(List<McpTool> tools) {
        tools.forEach(t -> this.tools.put(t.name(), t));
    }

    @GetMapping("/mcp")
    ResponseEntity<Void> noStream() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
    }

    @PostMapping("/mcp")
    ResponseEntity<Map<String, Object>> rpc(@RequestBody Map<String, Object> request, CurrentUser user) {
        Object id = request.get("id");
        String method = String.valueOf(request.get("method"));
        @SuppressWarnings("unchecked")
        Map<String, Object> params = request.get("params") instanceof Map<?, ?> p ? (Map<String, Object>) p : Map.of();
        if (id == null) {
            return ResponseEntity.accepted().build();   // a notification (e.g. notifications/initialized): no answer
        }
        try {
            return switch (method) {
                case "initialize" -> ResponseEntity.ok().header("Mcp-Session-Id", UUID.randomUUID().toString())
                        .body(result(id, initialize(params)));
                case "ping" -> ResponseEntity.ok(result(id, Map.of()));
                case "tools/list" -> ResponseEntity.ok(result(id, Map.of("tools", list())));
                case "tools/call" -> ResponseEntity.ok(result(id, call(params, user)));
                default -> ResponseEntity.ok(error(id, -32601, "Method not found: " + method));
            };
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(error(id, -32602, e.getMessage()));
        }
    }

    private Map<String, Object> initialize(Map<String, Object> params) {
        String requested = String.valueOf(params.get("protocolVersion"));
        return Map.of("protocolVersion", PROTOCOL_VERSIONS.contains(requested) ? requested : PROTOCOL_VERSIONS.getFirst(),
                "capabilities", Map.of("tools", Map.of("listChanged", false)),
                "serverInfo", Map.of("name", "akiip-ops-mcp-server", "version", "0.1.0"),
                "instructions", "Operations tools for the payments platform. Read-only tools are safe to call; "
                        + "write tools change systems and go through AKIIP's approval workflow.");
    }

    private List<Map<String, Object>> list() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (McpTool tool : tools.values()) {
            list.add(Map.of("name", tool.name(), "title", tool.title(), "description", tool.description(),
                    "inputSchema", tool.inputSchema(),
                    "annotations", Map.of("readOnlyHint", tool.readOnly(), "destructiveHint", tool.destructive())));
        }
        return list;
    }

    private Map<String, Object> call(Map<String, Object> params, CurrentUser user) {
        String name = String.valueOf(params.get("name"));
        McpTool tool = tools.get(name);
        if (tool == null) {
            throw new IllegalArgumentException("Unknown tool: " + name);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> arguments = params.get("arguments") instanceof Map<?, ?> a ? (Map<String, Object>) a : Map.of();
        log.info("tools/call {} by {} ({})", name, user.username(), user.tenantId());
        McpTool.Result result;
        try {
            result = tool.call(arguments, user);
        } catch (RuntimeException e) {
            result = McpTool.Result.failed(name + " failed: " + e.getMessage());
        }
        return Map.of("content", List.of(Map.of("type", "text", "text", result.text())),
                "structuredContent", result.structured(), "isError", result.error());
    }

    private static Map<String, Object> result(Object id, Object result) {
        return Map.of("jsonrpc", "2.0", "id", id, "result", result);
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        return Map.of("jsonrpc", "2.0", "id", id, "error", Map.of("code", code, "message", message));
    }
}
