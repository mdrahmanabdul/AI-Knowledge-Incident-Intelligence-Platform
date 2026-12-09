package com.akiip.toolexecutionservice.application;

import java.util.List;
import java.util.Map;

/** PORT: an MCP client (JSON-RPC over HTTP), calling servers with the acting user's token. */
public interface McpClient {

    /** A tool as described by tools/list. */
    record ServerTool(String name, String title, String description, Map<String, Object> inputSchema, boolean readOnly,
                      boolean destructive) {
    }

    List<ServerTool> listTools(String serverUrl, String token);

    /** tools/call. isError true = the tool ran but reported a failure. */
    record CallResult(String text, Map<String, Object> structured, boolean isError) {
    }

    /** @throws RuntimeException when the server is unreachable or answers with a JSON-RPC error */
    CallResult call(String serverUrl, String token, String tool, Map<String, Object> arguments);
}
