package com.akiip.mcp.tools;

import com.akiip.commons.security.CurrentUser;

import java.util.Map;

/**
 * One MCP tool. {@link #inputSchema()} is a JSON Schema (as maps) that tools/list publishes and
 * tool-execution-service validates arguments against before calling.
 */
public interface McpTool {

    String name();

    String title();

    String description();

    Map<String, Object> inputSchema();

    /** MCP annotation readOnlyHint: the tool does not change anything. */
    boolean readOnly();

    /** MCP annotation destructiveHint: the change may be hard to undo (restart, delete, rollback). */
    default boolean destructive() {
        return false;
    }

    Result call(Map<String, Object> arguments, CurrentUser user);

    /**
     * @param text       human-readable result (MCP content of type text)
     * @param structured the same as JSON (MCP structuredContent), used by AKIIP services
     * @param error      true = the tool ran but failed (MCP isError)
     */
    record Result(String text, Map<String, Object> structured, boolean error) {

        public static Result ok(String text, Map<String, Object> structured) {
            return new Result(text, structured, false);
        }

        public static Result failed(String text) {
            return new Result(text, Map.of(), true);
        }
    }

    static Map<String, Object> schema(Map<String, Object> properties, String... required) {
        return Map.of("type", "object", "properties", properties, "required", java.util.List.of(required),
                "additionalProperties", false);
    }

    static Map<String, Object> string(String description) {
        return Map.of("type", "string", "description", description, "maxLength", 500);
    }

    static Map<String, Object> integer(String description, int min, int max) {
        return Map.of("type", "integer", "description", description, "minimum", min, "maximum", max);
    }
}
